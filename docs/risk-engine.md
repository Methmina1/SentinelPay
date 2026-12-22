# SentinelPay Deterministic Rule-Based Risk Engine

The risk engine is a Java-only, deterministic, explainable scoring layer integrated into
`POST /api/transfers`. It uses the existing PostgreSQL schema (no new tables, no balance
column, no external ML service) and executes inside the transfer's single database
transaction.

> The score is a heuristic sum of rule weights capped at `1.0000`, **not** a calibrated
> probability of fraud. All demonstration thresholds are synthetic and externally
> configurable via `sentinelpay.risk.*`.

## Responsibilities

| Component | Responsibility |
| --- | --- |
| `risk/config/RiskProperties.java` | `@ConfigurationProperties(prefix = "sentinelpay.risk")`, `@Validated` with Bean Validation on every threshold, window and weight. |
| `risk/model/RiskFeatureSnapshot.java` | Immutable collection of facts used by rules. |
| `risk/repository/RiskFeatureRepository.java` | Read-only, parameterized SQL over `transfers` against PostgreSQL. |
| `risk/service/RiskFeatureService.java` | Builds the snapshot from real DB facts plus the pre-transfer available balance supplied by `TransferService`. |
| `risk/rules/*Rule.java` | Five independent `RiskRule` implementations; each returns at most one `RiskRuleResult` with factor code, explanation and weight. |
| `risk/service/RiskEngineService.java` | Pure aggregation (`BigDecimal`, `min(1.0, sum)` rounded `HALF_UP` to 4 decimals), deterministic factor ranking and decision selection. No I/O. |
| `risk/service/RiskAssessmentService.java` | Mandatory-transaction orchestration: features → engine → append-only `risk_assessments`/`risk_factors` → `RISK_DECISION` audit row. |
| `transfer/service/TransferService.java` | Acquires sender lock, reads `account_balances` pre-transfer available balance, calls assessment, applies decision, completes idempotency record. Contains no rule logic. |
| `audit/AuditEventService.java` | `recordTransferEvent(...)` uses `Propagation.MANDATORY` so the audit row commits or rolls back with the transfer; `recordAuthEvent(...)` keeps `REQUIRES_NEW`. |

## Feature collection

All queries are parameterized (`NamedParameterJdbcTemplate`) and only ever read
`transfers` with `transfer_kind = 'WALLET_TRANSFER'` and
`status IN ('COMPLETED', 'REVERSED')`. `REQUESTED`, pending, `REJECTED` and `BLOCKED`
transfers never contribute. Every query excludes the current transfer
(`id <> :currentTransferId`) and restricts `created_at` to strictly before the
**current transfer's `created_at`** (the evaluation reference time), so future data
cannot leak into the baseline.

Collected facts:

- 5-minute and 60-minute outgoing transfer counts and 60-minute outgoing total.
- 30-day outgoing count and average amount.
- Whether the sender previously sent a qualifying transfer to this recipient.
- 60-minute incoming count for the recipient.
- UTC hour of the reference timestamp.
- Currency-specific structuring lower/upper band and count of prior qualifying
  outgoing transfers inside that band.
- `availableBalanceMinor`: read from `account_balances` while holding the sender row
  lock, after ownership/eligibility checks and before any hold or posting for the
  current transfer.

## Rules, weights and defaults

Weights are additive and capped at `1.0000`.

| Factor code | Class | Default weight | Trigger condition |
| --- | --- | --- | --- |
| `AMOUNT_ABOVE_HISTORY` | `AmountVsHistoryRule` | `0.25` | At least `history.min-samples` (5) qualifying outgoing transfers in `history.lookback` (30d), positive historical average, and `amountMinor > average × history.amount-multiplier` (`3.0`). |
| `HIGH_TRANSFER_VELOCITY` | `VelocityRule` | `0.30` | Current transfer included: 5-minute outgoing count `> 3`, OR 60-minute outgoing count `> 8`, OR 60-minute outgoing total `> 10,000,000` minor units. |
| `NEW_RECIPIENT_LARGE_AMOUNT` | `NewRecipientLargeAmountRule` | `0.30` | A positive large-transfer threshold is configured for the transfer currency (default `LKR=5,000,000`, i.e. 50,000.00), no prior qualifying transfer from sender to recipient, and `amountMinor >= threshold`. Unconfigured currencies log once and skip this threshold-dependent rule. |
| `RAPID_ACCOUNT_DRAIN` | `RapidDrainRule` | `0.25` | `availableBalanceMinor > 0` and `amountMinor / availableBalanceMinor >= rapid-drain.ratio` (`0.80`), computed with `BigDecimal` and never dividing by zero. |
| `REPEATED_NEAR_THRESHOLD_TRANSFERS` | `StructuringRule` | `0.35` | Threshold configured for the currency; lower band = `ceil(threshold × structuring.lower-ratio)` (`0.90`), upper band = `threshold` (exclusive); prior qualifying outgoing transfers in `structuring.window` (60m) plus the current transfer if it lies in `[lower, upper)` is `>= structuring.min-count` (`3`). |

Thresholds are never borrowed across currencies. `RiskProperties` enforces order
(`step-up < hold < block`), non-negative windows/limits, ratios in `[0,1]` and positive
currency thresholds at startup.

## Scoring, ranking and decisions

- Score = `min(1.0, Σ weights of triggered rules)` rounded to 4 decimals (`HALF_UP`),
  stored in `risk_assessments.score NUMERIC(5,4)`.
- Factors are ranked from `1` with no gaps, ordered by **descending importance**, then
  **ascending `factor_code`** for deterministic tie-breaking. Each row stores
  `factor_type = 'RULE'`, `factor_code`, human-readable `explanation` and
  `importance NUMERIC(12,6)` equal to its rule weight.
- Decision boundaries are inclusive lower bounds using `BigDecimal.compareTo`:

| Score | Decision |
| --- | --- |
| `< 0.25` | `ALLOW` |
| `0.25` – `< 0.50` | `STEP_UP` |
| `0.50` – `< 0.80` | `HOLD` |
| `>= 0.80` | `BLOCK` |

Every new transfer produces exactly one `risk_assessments` row with
`scoring_source = 'RULES_ONLY'`, `model_version = NULL`, and only the factors of
triggered rules (an `ALLOW` with no factors still persists score `0.0000`).
Assessments and factors are append-only; re-assessment inserts a new assessment row
without altering earlier rows.

## Decision execution and HTTP status

`TransferService.applyDecision` executes inside the same `@Transactional` boundary:

| Decision | Transfer status | HTTP status | Ledger | Account hold | Review case |
| --- | --- | --- | --- | --- | --- |
| `ALLOW` | `COMPLETED` with `completed_at` | `201 Created` | One `ORIGINAL` transaction, balanced debit/credit entries | none | none |
| `STEP_UP` | `PENDING_VERIFICATION`, `completed_at = NULL` | `202 Accepted` | none | one `ACTIVE` hold, `closed_at = NULL` | none |
| `HOLD` | `PENDING_REVIEW`, `completed_at = NULL` | `202 Accepted` | none | one `ACTIVE` hold, `closed_at = NULL` | one `OPEN` case, `assigned_user_id`/`resolution_note`/`resolved_at` NULL |
| `BLOCK` | `BLOCKED`, `completed_at = NULL` | `422 Unprocessable Content` | none | none | none |

`TransferResponse` contains no risk fields. Risk audit is recorded as one
`audit_events` row with `event_type = 'RISK_DECISION'`, `transfer_id` set,
`case_id = NULL` (the schema forbids both), and details
`decision=<...>;score=<...>;scoringSource=RULES_ONLY;factors=<comma-separated codes|none>`.

## Transactions, fail-closed behavior and idempotency

- One DB transaction covers idempotency claim, sender lock, balance check,
  `REQUESTED` transfer insert, feature collection, assessment + factors + audit,
  decision side effects and `idempotency_keys.markCompleted` (with the actual HTTP
  status and serialized response body).
- Any exception in feature collection, scoring, persistence, audit, ledger, hold or
  case creation rolls back the entire transaction. Risk failures are never caught and
  converted to `ALLOW`; there is no silent fallback.
- Replays with the same `(actor_user_id, operation, idempotency_key, payload hash)`
  return the originally stored HTTP status and `TransferResponse`, without creating a
  second transfer, assessment, factor, ledger transaction, hold or case. A different
  payload under the same key returns `409 Conflict`. Concurrent identical requests are
  serialized by the idempotency claim; concurrent spending attempts are serialized by
  the sender row lock.

## Security boundaries

- No `RiskController` or customer-facing risk endpoints exist. Clients cannot supply a
  score, decision, factor list or scoring source; unknown JSON properties are ignored
  and the server recomputes the assessment.
- There is no Python/ML invocation, fake ML score or analyst approve/reject endpoint.
- Authentication, CSRF, ownership, active-user and sender/recipient customer-account
  checks from the existing transfer flow remain in force before risk evaluation.

## Configuration keys

See `backend/src/main/resources/application.properties` (`sentinelpay.risk.*`) for the
complete defaults:

```
sentinelpay.risk.decision.step-up=0.25
sentinelpay.risk.decision.hold=0.50
sentinelpay.risk.decision.block=0.80
sentinelpay.risk.weights.amount-vs-history=0.25
sentinelpay.risk.weights.velocity=0.30
sentinelpay.risk.weights.new-recipient-large-amount=0.30
sentinelpay.risk.weights.rapid-drain=0.25
sentinelpay.risk.weights.structuring=0.35
sentinelpay.risk.history.lookback=30d
sentinelpay.risk.history.min-samples=5
sentinelpay.risk.history.amount-multiplier=3.0
sentinelpay.risk.velocity.window1=5m
sentinelpay.risk.velocity.max-transfers-window1=3
sentinelpay.risk.velocity.window2=60m
sentinelpay.risk.velocity.max-transfers-window2=8
sentinelpay.risk.velocity.total-amount-window2-minor=10000000
sentinelpay.risk.new-recipient.large-transfer-threshold-minor.LKR=5000000
sentinelpay.risk.rapid-drain.ratio=0.80
sentinelpay.risk.structuring.window=60m
sentinelpay.risk.structuring.lower-ratio=0.90
sentinelpay.risk.structuring.min-count=3
```

## Verification

Run `cd backend && .\mvnw.cmd clean verify` (uses Testcontainers `postgres:17` with
`backend/SQL/SentinelPay_Database_Schema.sql`). The suite includes unit tests for all
five rules and score/decision mapping, plus real-PostgreSQL integration tests for
feature isolation and exclusions, scoring/decision persistence and append-only history,
all four decision workflows and end-to-end scenarios, idempotency and concurrency,
fail-closed rollback, HTTP security/data leakage and a full HTTP end-to-end replay.
