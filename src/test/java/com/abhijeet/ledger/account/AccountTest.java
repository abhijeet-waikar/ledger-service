package com.abhijeet.ledger.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.abhijeet.ledger.common.LedgerException;
import org.junit.jupiter.api.Test;

/** Fast unit tests for the account's money rules. No Spring, no database. */
class AccountTest {

    @Test
    void creditThenDebitUpdatesBalance() {
        Account account = new Account("t1", "alice", Account.Type.CUSTOMER, "INR");

        assertThat(account.credit(1_000)).isEqualTo(1_000);
        assertThat(account.debit(400)).isEqualTo(600);
    }

    @Test
    void customerAccountCannotGoNegative() {
        Account account = new Account("t1", "alice", Account.Type.CUSTOMER, "INR");
        account.credit(100);

        assertThatThrownBy(() -> account.debit(101))
                .isInstanceOfSatisfying(LedgerException.class,
                        e -> assertThat(e.code()).isEqualTo("INSUFFICIENT_FUNDS"));
        assertThat(account.getBalanceMinor()).isEqualTo(100);
    }

    @Test
    void systemAccountMayGoNegative() {
        Account funding = new Account("t1", "funding", Account.Type.SYSTEM, "INR");

        assertThat(funding.debit(5_000)).isEqualTo(-5_000);
    }

    @Test
    void rejectsNonPositiveAmounts() {
        Account account = new Account("t1", "alice", Account.Type.CUSTOMER, "INR");

        assertThatThrownBy(() -> account.credit(0)).isInstanceOf(LedgerException.class);
        assertThatThrownBy(() -> account.debit(-1)).isInstanceOf(LedgerException.class);
    }

    @Test
    void overflowIsDetectedNotWrapped() {
        Account account = new Account("t1", "alice", Account.Type.CUSTOMER, "INR");
        account.credit(Long.MAX_VALUE);

        assertThatThrownBy(() -> account.credit(1)).isInstanceOf(ArithmeticException.class);
    }
}
