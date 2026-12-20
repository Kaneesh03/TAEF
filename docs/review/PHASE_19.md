# Phase 19 · Live Nexa recovery monitor

Historical design. [Phase 20](PHASE_20.md) replaces the embedded console with a separate operator lab and customer checkout.

## Plan and scope

1. Keep the existing administrative dashboard available. Build a dedicated React view for the isolated Nexa demo.
2. Match Nexa orders to TAEF audits using the registered transaction ID. Keep credentials server-side.
3. Show the simulator and the recovery trace together. Poll once a second after the previous request finishes, follow new orders and support pinning.
4. Compare the dashboard feed against both systems during the five Phase 18 scenarios.

## Run

Use the [Phase 18 prerequisites](PHASE_18.md) and install taef-dashboard dependencies with npm ci in that directory if missing. From the TAEF project run

```powershell
.\gradlew.bat baselineClasspath
node scripts/recovery-baseline.mjs 1 1 --nexa
```

Open the printed **TAEF live dashboard** address ending in /live/index.html. The port changes on each run. The launcher builds the dashboard into a temporary copy of Nexa. Only that copy serves /api/live and permits same-origin embedding of /demo. Never expose this local, unauthenticated demo to a network. Ctrl+C ends the session and clears the temporary databases.

## Present to an evaluator

Choose **Timeout after commit** in the simulator. Follow the newest order. Compare the Nexa order number and TAEF transaction ID. Watch the audit timeline for the uncertain state even if recovery finishes between polls. Check the participant reports, their reliability at capture and the fusion scores. Confirm that the order completes, stock commits and the ledger shows one charge. Replay the same key and check that the order number, attempts and charges stay unchanged.

Run **Payment declined** to see compensation and stock release. Run **Payment participant unavailable** to see escalation. Unconfirmed means there is no ledger entry yet. The payment outcome remains uncertain. Select any of the 50 most recent mapped orders to keep inspecting it during later checkouts.

The top status comes from the persisted TAEF transaction. Confidence, scores and the derived decision are recalculated from stored observations when the audit is read. They can change over time. The duration measures creation to last TAEF update, including normal processing. Nexa and TAEF are sampled separately and may briefly differ. The simulator moves no funds.

## Verification

Run `node scripts/recovery-baseline.mjs 1 1 --nexa-test` to build both frontends and verify the dashboard route, frame policy, checkout outcomes, audit evidence, ledger and inventory. Run `npm run typecheck` in taef-dashboard for the React types.
