#!/usr/bin/env bash
# Generates traffic for the Grafana dashboard: 200 transfers, 10 in parallel, ~10% deliberate failures.
set -euo pipefail

BASE=${BASE:-http://localhost:8080}
TENANT=${TENANT:-load-tenant}
N=${N:-200}

json_field() { python3 -c "import sys, json; print(json.load(sys.stdin)['$1'])"; }
new_account() {
  curl -sS -X POST "$BASE/v1/accounts" -H "Content-Type: application/json" -H "X-Tenant-Id: $TENANT" \
    -d "{\"ownerRef\":\"$1\",\"type\":\"$2\",\"currency\":\"INR\"}" | json_field id
}

FUNDING=$(new_account funding SYSTEM)
A=$(new_account a CUSTOMER)
B=$(new_account b CUSTOMER)
for acc in $A $B; do
  curl -sS -o /dev/null -X POST "$BASE/v1/transfers" -H "Content-Type: application/json" -H "X-Tenant-Id: $TENANT" \
    -H "Idempotency-Key: seed-$acc" -d "{\"fromAccountId\":\"$FUNDING\",\"toAccountId\":\"$acc\",\"amountMinor\":10000000,\"currency\":\"INR\"}"
done

send() {
  local i=$1 from=$A to=$B amount=100
  (( i % 2 )) && { from=$B; to=$A; }
  (( i % 10 == 0 )) && amount=999999999   # deliberate INSUFFICIENT_FUNDS
  curl -sS -o /dev/null -w "%{http_code}\n" -X POST "$BASE/v1/transfers" -H "Content-Type: application/json" \
    -H "X-Tenant-Id: $TENANT" -H "Idempotency-Key: load-$RANDOM-$i-$$" \
    -d "{\"fromAccountId\":\"$from\",\"toAccountId\":\"$to\",\"amountMinor\":$amount,\"currency\":\"INR\"}"
}
export -f send
export BASE TENANT A B

seq 1 "$N" | xargs -P 10 -I{} bash -c 'send {}' | sort | uniq -c
echo "Done. Check http://localhost:3000 (Ledger service overview dashboard)."
