# Phase 20 · Nexa storefront and TAEF operator lab

## Plan

1. Remove public diagnostic pages, simulation inputs and technical receipts.
2. Use the original TAEF dashboard on port 8082. Associate a temporary fault with one browser and consume it atomically with a new order.
3. Show real payment progress on the receipt and detailed evidence in the private dashboard.
4. Exercise all five paths through the customer API and verify authorization, replays, stock and charges.

## Start a fresh demo

Keep the updated Nexa folder alongside TAEF or set NEXA_DIR. Install both frontend projects' dependencies, set JAVA_HOME to JDK 25 and have Node 22+ and PostgreSQL 16 tools available. Set PG_BIN if necessary. Run from TAEF in PowerShell.

```powershell
.\start-nexa.bat
```

The launcher builds the Java services, provisions a disposable Nexa tenant and starts TAEF on 8080, the original dashboard on 8082 and the Nexa store on 3000. Stop any older instances on these ports first. No separate npm commands are required.

Open http://localhost:8082 and paste the temporary Nexa tenant credential printed in that terminal. Keep the credential private. Click **Open Nexa** to open the store in the same browser profile. If typing the URLs manually use localhost on both tabs or 127.0.0.1 on both tabs so the one-time fault cookie reaches the store.

The customer sees Payment initiated → Provider approved → Received by Nexa → Payment complete. Later steps can appear together if already confirmed. A timeout does not establish that the provider approved a charge. Nexa waits for evidence and shows a delay or review instead. Use fictional details only. This local checkout does not submit bank payments.

## Show the evaluator

1. Select **Timeout after payment** in the TAEF Simulation Lab dropdown. The selection arms immediately.
2. Click **Open Nexa**. Keep both tabs in the same browser profile. Place the two windows side by side.
3. Add a product to the cart, proceed to checkout and pay with fictional details. The receipt refreshes automatically. If recovery finishes quickly, the receipt still shows the delayed confirmation.
4. Compare the order numbers. In TAEF inspect payment, inventory and order reports, trust at capture, the derived score and the persisted decision in the timeline. Check the acknowledgement, single payment attempt and single charge.
5. Repeat with a decline and an unavailable participant. A decline releases stock. Uncertainty can require manual review and holds stock. An empty ledger does not establish that no debit occurred.

Each fault expires in ten minutes. A new selection replaces it. **Normal checkout** restores normal checkout. The next successfully created order in that browser consumes the fault, even in another tab. Rejected and replayed requests leave it armed. Find the NXA order number in the original transactions list and open its audit. The list refreshes every two seconds with Auto on.

## Metrics and limits

The dashboard overview uses TAEF tenant totals. The Nexa panel summarizes the last 50 mapped orders. Its duration is creation to last Nexa update. Blocked replays count repeated requests returned without another payment. The timeline holds the original decision. Confidence recalculated later can change as evidence ages.

The dashboard server hosts the simulation controls and checks the TAEF dashboard session. Nexa serves no monitoring pages. Ctrl+C stops the demo and discards its temporary data. The credential changes on each run.

## Automated checks

Run `.\start-nexa.bat --check` to test the default ports or `node scripts/recovery-baseline.mjs 1 1 --nexa-test`. The runner uses a private browser cookie and operator key, submits ordinary checkout payloads, tests unauthorized requests, replays an earlier checkout while the next fault is armed and checks the receipt, payment ledger, inventory and audit. It stops automatically.
