# Phase 15 — Evidence strength and confidence

Update: [Phase 16](PHASE_16.md) adds mandatory role checks and limits checkout scores and counts to the latest collection. The following describes Phase 15 in isolation.

## Plan

1. Keep the normalized state shares available to callers. Bound the winning confidence by the strength of recent, distinct observations.
2. Resolve repeated observations before computing support. Keep persisted history available for audit.
3. Use one fusion snapshot for the audit score and decision. Label the state shares in the dashboard.
4. Verify the numerical boundaries, recovery decisions, authenticated HTTP workflow and scheduled demo. Preserve existing decision thresholds.

## How the score works

TAEF considers the latest dated report from each distinct source for a transaction. Identical timestamps with conflicting states produce UNKNOWN using the lower reliability. Missing source IDs, states or timestamps are ignored. Nonpositive and nonfinite weights contribute neither votes nor corroboration. Future observations receive zero age. All historical rows remain available for inspection.

For each candidate state, let k count its positive-weight sources. The implementation calculates

    weight_i = clamp(reliability_i, 0, 1) × exp(−lambda × age_seconds_i)
    raw_s = sum(weight_i) × (1 + beta × ln(1 + k))
    share_s = raw_s / sum(raw across states)
    strength_s = 1 − product(1 − weight_i)
    confidence = min(share_winner, strength_winner)

The winner still comes from relative support. The complement product gives each additional source diminishing influence. For example, a second source rated 0.70 adds 70% of the remaining 0.30, yielding 0.91. This is a heuristic. Sources may be correlated, and the score has no empirical probability calibration. A tie returns UNKNOWN with the tied share bounded by the weakest tied strength. No positive weights produce UNKNOWN with zero scores and WAIT.

| Fresh observations | Winning share | Confidence | Existing policy |
| --- | --- | --- | --- |
| One SUCCESS at 0.10 | 100% | 10% | MANUAL_ESCALATION |
| The same SUCCESS at 0.70 three times | 100% | 70% | WAIT |
| Two different sources reporting SUCCESS at 0.70 | 100% | 91% | VERIFY_SUCCESS |
| FAILED at 0.90 and SUCCESS at 0.60 | 60% | 60% | WAIT |

The 0.50 and 0.85 thresholds are unchanged. A single sufficiently reliable, fresh report can still verify an outcome. The calculation cannot infer absent required participants, payment authority or independence from source IDs. Phase 16 should enforce those business constraints separately.

## Interpretation and checks

The API's scoresByState contains relative shares. The confidence field controls recovery. The audit presents a current calculation from persisted evidence, so it can decay after a terminal decision. The displayed decision uses that same calculation. The evidenceCount field counts stored observations, including superseded reports.

Run the [baseline commands](BASELINE.md) after recompiling. The manual run adds an untimed case after the measured samples. It gives payment a reliability of 0.10 and both other simulator sources zero weight in the disposable database. The HTTP audit returned 100% support, 9.997% confidence after decay and MANUAL_ESCALATION. The reservation remained RESERVED. No financial operation was performed.
