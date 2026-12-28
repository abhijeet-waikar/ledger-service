#!/usr/bin/env bash
# End-to-end walkthrough of the API. Needs: make up, and the app running on :8080.
set -euo pipefail

BASE=${BASE:-http://localhost:8080}
TENANT=${TENANT:-demo-tenant}

json_field() { python3 -c "import sys, json; print(json.load(sys.stdin)['$1'])"; }

post() { # path body [idempotency-key]
  local extra=()
  [[ -n "${3:-}" ]] && extra=(-H "Idempotency-Key: $3")
  curl -sS -X POST "$BASE$1" -H "Content-Type: application/json" -H "X-Tenant-Id: $TENANT" ${extra[@]+"${extra[@]}"} -d "$2"
}
get() { curl -sS "$BASE$1" -H "X-Tenant-Id: $TENANT"; }

step() { printf '\n\033[1;34m== %s\033[0m\n' "$1"; }

step "1. Create a SYSTEM funding account and two customer wallets (INR)"
FUNDING=$(post /v1/accounts '{"ownerRef":"funding","type":"SYSTEM","currency":"INR"}' | json_field id)
ALICE=$(post /v1/accounts '{"ownerRef":"alice","type":"CUSTOMER","currency":"INR"}' | json_field id)
BOB=$(post /v1/accounts '{"ownerRef":"bob","type":"CUSTOMER","currency":"INR"}' | json_field id)
echo "funding=$FUNDING alice=$ALICE bob=$BOB"

step "2. Fund Alice with Rs 1,000 (100000 paise): money enters via the SYSTEM account"
post /v1/transfers "{\"fromAccountId\":\"$FUNDING\",\"toAccountId\":\"$ALICE\",\"amountMinor\":100000,\"currency\":\"INR\",\"reference\":\"top-up\"}" "fund-$ALICE"
echo

step "3. Alice pays Bob Rs 250, with Idempotency-Key pay-$ALICE"
KEY="pay-$ALICE"
BODY="{\"fromAccountId\":\"$ALICE\",\"toAccountId\":\"$BOB\",\"amountMinor\":25000,\"currency\":\"INR\",\"reference\":\"dinner\"}"
curl -sS -i -X POST "$BASE/v1/transfers" -H "Content-Type: application/json" -H "X-Tenant-Id: $TENANT" \
  -H "Idempotency-Key: $KEY" -d "$BODY" | grep -iE '^HTTP|^Idempotent-Replayed|^\{'

step "4. Client timed out and RETRIES with the same key: same transfer returned, no second debit"
curl -sS -i -X POST "$BASE/v1/transfers" -H "Content-Type: application/json" -H "X-Tenant-Id: $TENANT" \
  -H "Idempotency-Key: $KEY" -d "$BODY" | grep -iE '^HTTP|^Idempotent-Replayed|^\{'

step "5. Same key, DIFFERENT amount: rejected (client bug)"
post /v1/transfers "{\"fromAccountId\":\"$ALICE\",\"toAccountId\":\"$BOB\",\"amountMinor\":99999,\"currency\":\"INR\"}" "$KEY"
echo

step "6. Overdraft attempt: rejected with INSUFFICIENT_FUNDS"
post /v1/transfers "{\"fromAccountId\":\"$BOB\",\"toAccountId\":\"$ALICE\",\"amountMinor\":99999999,\"currency\":\"INR\"}" "overdraft-$BOB"
echo

step "7. Balances (alice 75000, bob 25000, funding -100000: they sum to zero)"
for id in $ALICE $BOB $FUNDING; do get "/v1/accounts/$id"; echo; done

step "8. Alice's statement: immutable ledger entries, newest first"
get "/v1/accounts/$ALICE/entries"
echo

step "Done. Now open Jaeger (http://localhost:16686, service ledger-service) to see the traces."
