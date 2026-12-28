package com.abhijeet.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.abhijeet.ledger.account.AccountDtos.AccountResponse;
import com.abhijeet.ledger.common.RequestHeaders;
import com.abhijeet.ledger.transfer.TransferDtos.TransferResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * End-to-end tests through the real HTTP API against real Postgres, Redis and Kafka.
 * Each test uses its own random tenant, so tests never see each other's data.
 */
class LedgerFlowIT extends IntegrationTestBase {

    @Autowired
    TestRestTemplate http;

    @Autowired
    JdbcTemplate jdbc;

    String tenant;
    UUID funding;

    @BeforeEach
    void newTenant() {
        tenant = "t-" + UUID.randomUUID().toString().substring(0, 8);
        funding = createAccount("SYSTEM", "INR");
    }

    @Test
    void transferMovesMoneyAndKeepsLedgerBalanced() {
        UUID alice = createAccount("CUSTOMER", "INR");
        UUID bob = createAccount("CUSTOMER", "INR");

        assertThat(transfer(newKey(), funding, alice, 10_000).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(transfer(newKey(), alice, bob, 2_500).getStatusCode()).isEqualTo(HttpStatus.CREATED);

        assertThat(balance(alice)).isEqualTo(7_500);
        assertThat(balance(bob)).isEqualTo(2_500);
        assertThat(balance(funding)).isEqualTo(-10_000);
        assertLedgerInvariants();
    }

    @Test
    void retryWithSameKeyReturnsSameTransferAndMovesMoneyOnce() {
        UUID alice = createAccount("CUSTOMER", "INR");
        String key = newKey();

        ResponseEntity<TransferResponse> first = transfer(key, funding, alice, 5_000);
        ResponseEntity<TransferResponse> retry = transfer(key, funding, alice, 5_000);

        assertThat(retry.getBody().id()).isEqualTo(first.getBody().id());
        assertThat(first.getHeaders().getFirst(RequestHeaders.IDEMPOTENT_REPLAYED)).isEqualTo("false");
        assertThat(retry.getHeaders().getFirst(RequestHeaders.IDEMPOTENT_REPLAYED)).isEqualTo("true");
        assertThat(balance(alice)).isEqualTo(5_000);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM transfers WHERE tenant_id = ? AND idempotency_key = ?",
                Long.class, tenant, key)).isEqualTo(1L);
    }

    @Test
    void sameKeyWithDifferentBodyIsRejected() {
        UUID alice = createAccount("CUSTOMER", "INR");
        String key = newKey();
        transfer(key, funding, alice, 5_000);

        ResponseEntity<Map> reused = transferRaw(key, funding, alice, 9_999);

        assertThat(reused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(reused.getBody()).containsEntry("code", "IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void insufficientFundsIsRejectedAndNothingIsWritten() {
        UUID alice = createAccount("CUSTOMER", "INR");
        UUID bob = createAccount("CUSTOMER", "INR");
        transfer(newKey(), funding, alice, 1_000);

        ResponseEntity<Map> response = transferRaw(newKey(), alice, bob, 1_001);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(response.getBody()).containsEntry("code", "INSUFFICIENT_FUNDS");
        assertThat(balance(alice)).isEqualTo(1_000);
        assertThat(entryCount(bob)).isZero();
    }

    @Test
    void currencyMismatchIsRejected() {
        UUID usd = createAccount("CUSTOMER", "USD");

        ResponseEntity<Map> response = transferRaw(newKey(), funding, usd, 100);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(response.getBody()).containsEntry("code", "CURRENCY_MISMATCH");
    }

    @Test
    void tenantsCannotSeeOrMoveEachOthersMoney() {
        UUID alice = createAccount("CUSTOMER", "INR");
        transfer(newKey(), funding, alice, 1_000);
        String myTenant = tenant;

        tenant = "t-other";
        UUID mallory = createAccount("CUSTOMER", "INR");
        ResponseEntity<Map> read = http.exchange("/v1/accounts/" + alice, HttpMethod.GET,
                new HttpEntity<>(headers(null)), Map.class);
        ResponseEntity<Map> steal = transferRaw(newKey(), alice, mallory, 1_000);

        assertThat(read.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(steal.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        tenant = myTenant;
        assertThat(balance(alice)).isEqualTo(1_000);
    }

    @Test
    void missingIdempotencyKeyIsBadRequest() {
        UUID alice = createAccount("CUSTOMER", "INR");
        HttpHeaders headers = headers(null);
        Map<String, Object> body = Map.of("fromAccountId", funding, "toAccountId", alice,
                "amountMinor", 100, "currency", "INR");

        ResponseEntity<Map> response = http.exchange("/v1/transfers", HttpMethod.POST,
                new HttpEntity<>(body, headers), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    /**
     * The interview question: "two transfers in opposite directions at the same time".
     * Without ordered locking this deadlocks; without locking at all it loses money.
     */
    @Test
    void concurrentOpposingTransfersNeitherDeadlockNorLoseMoney() throws Exception {
        UUID alice = createAccount("CUSTOMER", "INR");
        UUID bob = createAccount("CUSTOMER", "INR");
        transfer(newKey(), funding, alice, 100_000);
        transfer(newKey(), funding, bob, 100_000);

        int requests = 50;
        List<Future<ResponseEntity<TransferResponse>>> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(16)) {
            for (int i = 0; i < requests; i++) {
                boolean aliceToBob = i % 2 == 0;
                String key = newKey();
                results.add(pool.submit(() -> aliceToBob
                        ? transfer(key, alice, bob, 100)
                        : transfer(key, bob, alice, 70)));
            }
            for (Future<ResponseEntity<TransferResponse>> result : results) {
                assertThat(result.get().getStatusCode()).isEqualTo(HttpStatus.CREATED);
            }
        }

        // 25 x 100 out of alice, 25 x 70 in
        assertThat(balance(alice)).isEqualTo(100_000 - 25 * 100 + 25 * 70);
        assertThat(balance(bob)).isEqualTo(100_000 + 25 * 100 - 25 * 70);
        assertLedgerInvariants();
    }

    @Test
    void transferEventIsPublishedThroughTheOutbox() {
        UUID alice = createAccount("CUSTOMER", "INR");

        UUID transferId = transfer(newKey(), funding, alice, 500).getBody().id();

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM outbox_events WHERE aggregate_id = ? AND published_at IS NOT NULL",
                        Long.class, transferId)).isEqualTo(1L));
    }

    // ---------- invariants ----------

    /**
     * The two properties that make this a ledger rather than a table of balances:
     * 1. Money is conserved: all balances of a tenant (per currency) sum to zero.
     * 2. Each cached balance equals credits minus debits from the immutable entries.
     */
    private void assertLedgerInvariants() {
        Long total = jdbc.queryForObject(
                "SELECT COALESCE(SUM(balance_minor), 0) FROM accounts WHERE tenant_id = ? AND currency = 'INR'",
                Long.class, tenant);
        assertThat(total).as("sum of all balances").isZero();

        List<Map<String, Object>> mismatches = jdbc.queryForList("""
                SELECT a.id, a.balance_minor,
                       COALESCE(SUM(CASE e.direction WHEN 'CREDIT' THEN e.amount_minor ELSE -e.amount_minor END), 0) AS derived
                FROM accounts a
                LEFT JOIN ledger_entries e ON e.account_id = a.id
                WHERE a.tenant_id = ?
                GROUP BY a.id, a.balance_minor
                HAVING a.balance_minor <> COALESCE(SUM(CASE e.direction WHEN 'CREDIT' THEN e.amount_minor ELSE -e.amount_minor END), 0)
                """, tenant);
        assertThat(mismatches).as("accounts whose balance != sum of entries").isEmpty();
    }

    // ---------- helpers ----------

    private UUID createAccount(String type, String currency) {
        Map<String, Object> body = Map.of("ownerRef", "owner-" + UUID.randomUUID(), "type", type, "currency", currency);
        ResponseEntity<AccountResponse> response = http.exchange("/v1/accounts", HttpMethod.POST,
                new HttpEntity<>(body, headers(null)), AccountResponse.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return response.getBody().id();
    }

    private long balance(UUID accountId) {
        return http.exchange("/v1/accounts/" + accountId, HttpMethod.GET,
                new HttpEntity<>(headers(null)), AccountResponse.class).getBody().balanceMinor();
    }

    private long entryCount(UUID accountId) {
        return jdbc.queryForObject("SELECT count(*) FROM ledger_entries WHERE account_id = ?", Long.class, accountId);
    }

    private ResponseEntity<TransferResponse> transfer(String key, UUID from, UUID to, long amount) {
        return http.exchange("/v1/transfers", HttpMethod.POST,
                new HttpEntity<>(transferBody(from, to, amount), headers(key)), TransferResponse.class);
    }

    private ResponseEntity<Map> transferRaw(String key, UUID from, UUID to, long amount) {
        return http.exchange("/v1/transfers", HttpMethod.POST,
                new HttpEntity<>(transferBody(from, to, amount), headers(key)), Map.class);
    }

    private static Map<String, Object> transferBody(UUID from, UUID to, long amount) {
        return Map.of("fromAccountId", from, "toAccountId", to, "amountMinor", amount, "currency", "INR");
    }

    private HttpHeaders headers(String idempotencyKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(RequestHeaders.TENANT_ID, tenant);
        if (idempotencyKey != null) {
            headers.set(RequestHeaders.IDEMPOTENCY_KEY, idempotencyKey);
        }
        return headers;
    }

    private static String newKey() {
        return "key-" + UUID.randomUUID();
    }
}
