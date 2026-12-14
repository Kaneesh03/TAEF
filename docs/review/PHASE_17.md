# Phase 17 — Durable recovery delivery

## Plan

Separate initial detection from retry eligibility. Persist the decision and delivery work atomically. Claim delivery with a time limit, record each acknowledgement independently, and reconcile only when every required action has succeeded. Exercise interruption and retry against disposable PostgreSQL.

## Run the restart demonstration

Use the [local prerequisites](BASELINE.md) and run from the repository root.

```powershell
.\gradlew.bat baselineClasspath test
node scripts/recovery-baseline.mjs 1 1 --restart
```

The runner starts disposable PostgreSQL, the Java services and three local HTTP participants. It checks a payment returning HTTP 202, stops the server, restores payment confirmation and restarts the server with the worker enabled. Only payment should receive another action, with its original idempotency key. The runner also checks persistent cancellation failure and an evidence retry after a conflict. All data and calls are local. The first server is stopped between attempts, so this checks durable restart rather than a crash inside the remote service.

## What changes

* Initial IN_DOUBT detection uses the stuck threshold. Scheduled retries use next_retry_at. Worker polling and service latency add to the configured delay.
* Checkout verification writes the job and snapshots configured recovery actions in the same PostgreSQL transaction. Each action has its own participant, endpoint, action, key, attempt counter, HTTP status and acknowledgement timestamp. Participants without recoveryActionPath are observation-only. No remote delivery is expected from them.
* VERIFIED_SUCCESS and VERIFIED_FAILURE now represent verified decisions awaiting finalization. Recovery resumes the saved decision without taking a new vote. The worker claims due jobs with a database token. Unfinished claims become eligible after 90 seconds plus the per-call timeout allowance. The worker does not hold a database transaction open across action HTTP calls.
* Each acknowledgement is saved separately. The final reconciliation and job closure commit together. Only then can the transaction reach COMPLETED or COMPENSATED. A final local-only attempt can finish reconciliation after the last acknowledgement.
* Delivery has its own retry budget. The default three attempts have two backoff intervals of two and four seconds. Exhaustion moves the checkout to MANUAL_ESCALATION. Reservations are deliberately held without automatic expiry during delivery and after this escalation. Operators must reconcile external outcomes before releasing or committing these holds. An automatic manual-review resolution workflow is outside this phase.
* Automatic restart recovery requires taef.recovery.worker.enabled=true. The default remains false. The authenticated trigger also accepts pending verified transactions and respects the delivery due time. The audit API exposes recoveryActions and the dashboard separates verified states from terminal counts.

## HTTP contract

Return 204 only after completing the requested action. Alternatively, return 200 with JSON containing the exact idempotencyKey and action plus a final status. CONFIRM accepts SUCCESS, COMMITTED or CONFIRMED. CANCEL accepts CANCELLED or RELEASED. COMPENSATE accepts COMPENSATED, RELEASED or CANCELLED. A 202 response, missing confirmation, mismatched key or HTTP error leaves work outstanding.

Receivers must durably deduplicate by Idempotency-Key and return the prior outcome on replay. Delivery is at least once. A remote operation can succeed immediately before a lost reply or server crash. Stable keys let the receiver prevent a duplicate effect, but TAEF cannot guarantee that a third party implements deduplication.

## Local results

The restart run confirmed two acknowledgements before shutdown and three after recovery, with four HTTP action calls in total. Persistent failure escalated after measured retry gaps of 2.077 and 4.085 seconds. The evidence retry completed in 2.538 seconds with a 30-second initial threshold and a 250 ms worker interval. The test aged only the initial record to avoid waiting for first detection.
