# TAEF architecture and project review

Historical review before Phases 14 and 15. See the [baseline and scheduling update](BASELINE.md), [current confidence rules](PHASE_15.md) and [original stack and verification](STACK.md).

## The problem

A checkout sends a payment request and loses the response. The payment might already have succeeded. Blindly repeating the charge risks duplication, while cancelling the order risks leaving a paid customer without an order. TAEF records the uncertainty, gathers observations and chooses a recovery action. A business must still define which participant outcomes constitute success.

## Follow one transaction

1. An application authenticates with a bearer key. The server associates the request with an app. The Java TaefMiddlewareClient wraps the HTTP API. TransactionV1Controller creates a transaction through the coordinator and moves it to RUNNING. External references and requested resource locks travel with the registration.
2. On a lost response, the client posts to /api/v1/transactions/{id}/ambiguous. This marks the transaction IN_DOUBT. The response signals scheduling even when the worker is disabled. The explicit /recovery/trigger suffix on the transaction URL invokes the pipeline directly.
3. When enabled, RecoveryWorker checks for expired leases, exhausted attempts and eligible transactions. It claims work before processing. Defaults include a 30-second stuck threshold, 5-second polling delay, batches of 10 and three attempts with exponential backoff.
4. EvidenceCollectorImpl uses TenantParticipantRegistry to select configured HTTP adapters or fall back to built-in sources. It snapshots persisted reliability with each response. A communication error is logged and skipped. A participant explicitly reporting UNKNOWN contributes evidence.
5. EvidenceFusionService loads the transaction's stored reports. TrustAdaptiveFusionEngine scores each state. ThresholdRecoveryDecisionEngine decides whether to verify, wait or escalate. StateTransitionValidator constrains changes.
6. AutonomousRecoveryPipeline reconciles local resources after VERIFIED_SUCCESS or VERIFIED_FAILURE. The intended terminal outcomes are COMPLETED and COMPENSATED. The pipeline then dispatches remote recovery actions. Inspect remote acknowledgements separately because a local terminal state can survive a remote failure.
7. ReliabilityLearningService compares reports with the terminal outcome. TransactionAuditService and dashboard endpoints expose history and operational summaries. The React dashboard supports sessions, app selection, transaction search, audit inspection and participant listings.

## What the mathematics means

For each state, keep the latest report per source **within that state**. With k distinct sources supporting it, the default score is

    raw = sum(reliability × exp(−0.01 × age_in_seconds)) × (1 + 0.5 × ln(1 + k))
    confidence = raw / sum_of_all_state_scores

The highest share wins. A tie yields UNKNOWN. This is a custom weighted voting rule. The README's Dempster–Shafer description does not match the combination implemented here. Confidence measures relative support. Calibration against actual outcomes would be needed to interpret it as a probability.

| Evidence result | Default decision |
| --- | --- |
| No usable score | Wait |
| SUCCESS or FAILED at 85% or higher | Verify the winning outcome |
| Any candidate from 50% up to 85% exclusive | Wait |
| Nonzero result below 50%, or UNKNOWN at 85% or higher | Escalate |

Two fresh success reports of reliability 0.9 each against one failure of 0.8 give about 72.1% support for success. The system waits. If only a single success of reliability 0.1 is available, its share becomes 100%. Ageing all reports equally also leaves their shares unchanged while scores remain positive. Consider a minimum evidence requirement and explicit rules for critical participants. A payment report and an inventory report can both be accurate while describing different local outcomes.

The default learning update moves trust 10% of the remaining distance toward 1 for agreement or 0 for disagreement, bounded to 0.05–0.99. UNKNOWN is skipped. A score of 0.8 becomes 0.82 or 0.72. Because the engine helps determine the label, agreement can reinforce an incorrect decision. Evaluate learning against independent settlement records or simulator truth.

## Priorities before the demonstration

1. Align the README and presentation with the formula. Demonstrate weak single-source evidence, conflict, changed reports from the same participant and absence of evidence. The current grouping permits an old failure and a newer success from one source to count together.
2. Trace both IDs during checkout. CheckoutCoordinatorService simulates a timeout via faultMode and completes the local order on normal success without explicitly closing the registered TAEF transaction. Check for lingering RUNNING records. The registration exception path can also generate a local UUID without a server record.
3. Distinguish a recorded ambiguity from an active retry. Show the worker setting and audit history. Track per-participant acknowledgements durably, retry idempotently and surface incomplete remote recovery.
4. Replace the fallback admin key with mandatory configuration before shared deployment. Verify schema migrations, tenant isolation and recovery with the database integration suite.

## Evaluation plan

Use the simulator's payment, inventory and order status controls with the same transaction ID. Record ground truth separately. Trigger recovery, inspect the audit and compare final local and remote states. Repeat with the worker enabled to measure scheduling delay. Include a lost payment reply, conflicting reports, unavailable sources, stale observations and a failed remote action. Compare majority voting, fixed weights and adaptive weights on identical cases. Report wrong automatic decisions, automatic resolution rate, escalations, duplicate effects and median and p95 recovery time. Report unresolved cases separately so waiting cannot inflate accuracy.
