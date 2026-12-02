#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
: "${MYSQL_CONTAINER:?Set MYSQL_CONTAINER to the isolated MySQL container}"

suites=(
  GrabHttpContractIT GrabResponseRecoveryIT GrabReliabilityIT TimeoutRaceReliabilityIT
  PublishEscrowIT SettlementIT SettleConcurrencyIT JdbcLocalMessageConcurrencyIT TransactionReliabilityIT
  JdbcGrabReliabilityIT
)
selection=$(IFS=,; printf '%s' "${suites[*]}")
bash scripts/run-middleware-it.sh \
  "-Dtest=$selection" -Dsurefire.failIfNoSpecifiedTests=false -Dcampus.transaction.integration=true
python3 scripts/check-it-results.py "${suites[@]}"
