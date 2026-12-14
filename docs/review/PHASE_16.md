# Phase 16 — Checkout authority rules

## Plan

1. Bind the three checkout roles to distinct source IDs at tenant transaction creation.
2. Separate collection attempts so an old payment confirmation cannot fill a gap.
3. Apply the policy to decisions, execution and audits. Prevent direct state overrides.
4. Test high-confidence conflicts, missing reports, ordinary success and failure against disposable PostgreSQL.

## Decision rules

The Phase 15 engine proposes an action. The checkout policy can veto either automatic verification action. It preserves WAIT and MANUAL_ESCALATION. Every role must independently confirm the proposed state in the latest collection. Payment must reach the verification threshold (0.85 by default). Inventory and order must each reach 0.50. Each individual score includes time decay. These conservative defaults are design choices requiring evaluation with real merchant data.

| Payment | Inventory | Order | Outcome if score clears verification |
| --- | --- | --- | --- |
| Success | Success | Success | Verify success |
| Failed | Failed | Failed | Verify failure |
| Failed | Success | Success | Wait for resolution |
| Success | Failed | Failed | Wait for resolution |
| Missing, unknown or too weak in any required role | | | Wait for fresh evidence |

A veto leaves the reservation untouched by the decision. Existing lease expiry and retry escalation still apply. The dashboard shows the aggregate score and a separate decision reason. A high score can coexist with WAIT. Compensation here means local recovery operations. No real refund or charge occurs.

## Registration and compatibility

The server treats authenticated v1 transactions as checkouts. Unscoped legacy default_app transactions retain the generic decision engine. The request participantIds list cannot relax requirements. With no custom adapters, source IDs are PAYMENT, INVENTORY and ORDER. Those built-ins point at the simulator by default. Never treat simulator observations as real payment verification.

For dynamically configured tenants, register exactly one participant per role using PAYMENT or payment_gateway, INVENTORY or inventory_service, and ORDER or order_service. Matching ignores case, preserves the actual registered ID, and includes the app ID in the stored binding. Missing or ambiguous roles reject registration with HTTP 409. Other participants can contribute evidence without satisfying a required role. The binding pins source IDs, not endpoint URLs. Dynamic initial reliability defaults to 0.80, below the payment minimum. Set trust only on the basis of independently verified reliability.

Each collection writes a new batch UUID, including when all calls fail. The audit timeline retains all observations. The current checkout fusion count covers only the latest batch. Pre-V7 tenant records cannot verify automatically without source bindings. See the [migration guide](../MIGRATIONS.md).

Use the authenticated trigger only for IN_DOUBT transactions. The legacy transition, collection, execution and reconciliation routes reject checkout writes. The policy covers TAEF recovery. The sample storefront's local success path and real payment provider integration are separate work.

## Reproduce

```powershell
.\gradlew.bat baselineClasspath test
node scripts/recovery-baseline.mjs 20 5
node scripts/recovery-baseline.mjs 1 1 --demo-worker
```

The manual benchmark exercises adverse cases outside the timed workload. Local fixtures intentionally vary participant trust and availability. All fixture writes go to a disposable database.
