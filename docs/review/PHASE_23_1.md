# Phase 23.1 · Live monitoring and the Fault Injection Lab

Start `.\start-razorpay.ps1` and sign in to [TAEF](http://127.0.0.1:8082). Both cards are on the Nexa dashboard. The operator login also opens manual review.

## Automatic checkout

Leave the lab off. You can go straight to [Nexa](http://127.0.0.1:3000) without opening TAEF in a browser. The services must be running. Razorpay is in Test Mode.

Nexa registers the checkout and checks the stored payment against Razorpay. TAEF collects the payment, inventory and order observations for that transaction. Trust weights, observation age and decision thresholds guide recovery. The transaction timeline records observations and transitions. An audit recalculation may change as evidence ages. The recorded transition shows what actually happened.

## Demonstration

1. Switch on **Fault Injection Lab**. Live monitoring continues. Until you select an exercise, orders run normally.
2. Choose one of [nine exercises](PHASE_21.md#phase-212-demo-guide). Wait for confirmation and use **Open Nexa** in the same browser profile and on the same host. The next new checkout across those tabs consumes the selection. Replaying an existing checkout does not consume it.
3. Inspect the order in **Audit & Fusion**. The lab stays open for another selection. The three guided exercises rely on what you do in Checkout. The others simulate signals in the local integration.
4. Switch off to cancel an unused selection. Already-started orders retain their exercise. The lab also expires ten minutes after enabling or selecting an exercise, and clears on a fresh launcher start. Closing a browser tab alone does not cancel a selection.

Both modes share tenant history and reliability learning. For clean comparisons use an isolated test database. The separate local simulator keeps its five existing exercises.

Run `.\start-razorpay.ps1 -Check` for isolated gateway tests. The suite includes standard success, decline, webhook-only confirmation, delayed capture and lost callbacks without an armed exercise, plus all nine lab scenarios and operator review.
