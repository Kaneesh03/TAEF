# Phase 18 — Nexa checkout

Historical design. Use the [Phase 20 operator guide](PHASE_20.md) for the current demo. The public demo console is retired.

## Plan

1. Preserve the existing Nexa catalogue, cart, checkout, demo console and local-demo provider.
2. Register a tenant transaction before charging, protect checkout replay, and send actual HTTP requests to the Java payment simulator.
3. Serve order and stock evidence from Nexa PostgreSQL. Separate direct verification from a lost acknowledgement.
4. Apply only terminal TAEF outcomes atomically to Nexa stock, order and ledger. Refresh the customer and operator views while recovery is pending.
5. Launch both applications with independent disposable databases and verify success, decline, timeout, replay, stock and escalation through HTTP.

## Run the evaluator demo

Use PowerShell in the TAEF directory with JAVA_HOME pointing at JDK 25, Node 22+, PostgreSQL 16 tools and the integrated Nexa project with dependencies installed in ../nexa. Set NEXA_DIR or PG_BIN for different paths. The Nexa source lives separately from this repository.

```powershell
.\gradlew.bat baselineClasspath
node scripts/recovery-baseline.mjs 1 1 --nexa
```

The launcher builds an isolated copy, creates separate temporary databases, seeds 30 products, registers participants and starts both recovery workers. Use the printed storefront URL for a cart checkout or open the printed /demo URL for fault injection. Use fictional details. Ctrl+C stops the services and discards demo data.

1. Select **Timeout after commit**. The Java simulator records payment but returns a timeout. Nexa displays RECOVERY_PENDING.
2. Open the monitor. TAEF queries payment plus Nexa order and reservation evidence. After confirmation Nexa records one charge and commits stock.
3. Replay the request. Compare the order number, payment attempt and ledger count. Replaying the same key should preserve the original order.
4. Compare a decline and an unavailable participant. A decline releases inventory. Uncertainty leaves it reserved for review.

## Automated verification

Run `node scripts/recovery-baseline.mjs 1 1 --nexa-test` after building the classpath. This checks HTTP checkout, replay, access control, ledger counts, stock changes and the TAEF audit.

| Scenario | Nexa | TAEF | Recorded charges | Reservation |
| --- | --- | --- | --- | --- |
| Success | COMPLETED | COMPLETED | 1 | COMMITTED |
| Declined | FAILED | COMPENSATED | 0 | RELEASED |
| Timeout after commit | COMPLETED | COMPLETED | 1 | COMMITTED |
| Participant unavailable | MANUAL_REVIEW | MANUAL_ESCALATION | 0 | RESERVED |
| Manual review | MANUAL_REVIEW | MANUAL_ESCALATION | 0 | RESERVED |

## Integration boundaries

Nexa submits known responses to POST /api/v1/transactions/{id}/verify and reports uncertain responses through /ambiguous. Nexa's taef:sync process retries status checks without resubmitting payment. VERIFIED_SUCCESS and VERIFIED_FAILURE remain intermediate states. The final order, ledger and reservation updates share a database transaction.

This local setup uses simulated payment evidence and the existing Nexa catalogue currency. It cannot observe an external UPI app. Manual escalation requires independent reconciliation. An empty ledger during review cannot prove that a customer was never debited. Keep fault injection and loopback participant access confined to the demo.
