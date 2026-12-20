# Phase 21 · Razorpay Test Mode

## Plan

1. Keep the simulator as the default. Add a separate Windows launcher and isolated INR catalogue for hosted Checkout.
2. Price each order in Nexa, create a Razorpay order on the server and associate it with one local payment attempt and TAEF transaction.
3. Verify signed callbacks and optional webhooks. Independently query Razorpay for captured payment evidence, including when notifications disappear.
4. Reconcile through the existing dashboard and verify against local fixtures before a manual external test.

## Windows setup

Keep the updated Nexa project beside TAEF as described in [Phase 20](PHASE_20.md). Stop any existing demo before starting this one. In PowerShell from the TAEF folder run

```powershell
.\start-razorpay.ps1 -Configure
```

Enter the Test Key ID beginning with rzp_test_, then enter the Key Secret at the masked prompt. Press Enter for the optional webhook secret unless you have set up a separate signing secret. The local file is %LOCALAPPDATA%\TAEF\razorpay-test.xml. The ID is readable. Windows protects the secret fields for the same machine and user. Keep this file private. Running Configure again replaces the saved configuration. Do not add payment secrets to the repository or browser environment.

## Demonstrate recovery

Run `.\start-razorpay.ps1`. After startup, sign into [TAEF](http://localhost:8082) using the persistent tenant credential printed in the terminal. Keep the dashboard and Nexa in the same browser profile. Use **Open Nexa** so the hosts match. The local store is on port 3000, TAEF on 8080 and the dashboard on 8082.

1. First try a normal purchase using fictional details. The Razorpay launcher uses the existing sample prices as INR test amounts, with integer paise and no exchange-rate conversion. Choose a low-priced item. The gateway handles payment details.
2. Choose a successful test instrument from [Razorpay Checkout testing](https://razorpay.com/docs/payments/payment-gateway/web-integration/standard/integration-steps/). If UPI ID entry is available, use `success@razorpay`. Use a supported test card if UPI is unavailable. Never use real payment credentials.
3. Select **Timeout after payment** in the TAEF panel and place a new purchase within ten minutes. Choose a successful test payment again. This scenario suppresses the signed signals before reconciliation. The browser or gateway itself may still indicate success.
4. The worker checks the stored gateway order about every 15 seconds. Watch the order move through uncertainty, verification and confirmation. Inspect the NXA reference in TAEF, the payment evidence and acknowledgement, stock and ledger. Compare the capture in the Razorpay Test Mode dashboard.
5. Ctrl+C stops the application. [Phase 22](PHASE_22.md) retains both schemas in Supabase. Razorpay maintains its own Test Mode records. Use `.\start-nexa.bat` for the independent five-scenario Java simulator.

## Evidence and failure semantics

Nexa verifies the Checkout signature with the server's stored order ID and API secret. Webhooks use a separate HMAC over raw bytes. A valid signal wakes reconciliation. The [order payments API](https://razorpay.com/docs/api/orders/fetch-payments/) must return exactly one captured payment matching order, currency and amount, with no amount refunded. TAEF independently requests another server-side lookup before confirmation. Confirmation is read-only. A repeated notification cannot create a second checkout or ledger effect. The displayed attempt count measures Nexa submissions. Razorpay can record additional provider attempts.

## Phase 21.1 recovery

Nexa checks the provider every 15 seconds while processing. When every returned payment is a matching failed attempt, Nexa also checks the order amount, attempt count, attempted status and zero paid amount. A verified decline releases reserved stock once. TAEF rechecks the evidence before compensation. A missing response alone cannot mark an order paid or declined.

Closing Checkout signals a recheck. Allow about 30 seconds after dismissal for delayed evidence, or up to nine minutes from creation if the tab disappears, plus polling time. Nexa then hands uncertainty to TAEF. After the retry budget is exhausted, unresolved orders move to manual review with stock held. Check late captures manually. The demo uses automatic capture and has no automatic refunds or real-money settlement.

The active tenant count follows the refreshed overview. In Audit & Fusion compare the recorded state with the recalculated decision. Restarting only the sync worker preserves pending work. Restarting the Razorpay launcher reuses the same Supabase history.

## Phase 21.2 demo guide

In Razorpay Test Mode, turn on **Fault Injection Lab** and select a scenario on the original TAEF dashboard. Wait for the selection to save. Use **Open Nexa** in the same browser and place a new order within ten minutes. A new order consumes the selection. The selector returns to idle and the latest order shows the exercise. Match the order number in **Audit & Fusion**.

| Scenario | Checkout action | What to inspect |
| --- | --- | --- |
| Normal checkout | Pay successfully | Confirmed order and one ledger charge |
| Timeout after payment | Pay successfully | Callback ignored, worker verifies the capture |
| Payment declined | Fail the test payment | Verified decline, compensation and released stock |
| Abandoned checkout | Close the modal before paying | Grace period, retries and escalation |
| Payment service unavailable | Pay successfully | First payment evidence request returns 503, then retry |
| Delayed payment confirmation | Pay successfully | Two unknown payment observations before verification |
| Conflicting evidence | Pay successfully | Simulated inventory failure conflicts with captured payment |
| Manual verification | Pay successfully | Payment evidence withheld until escalation |
| Duplicate notification | Pay successfully | One verified signal replay, one ledger charge |

Normal checkout, decline and abandonment are guided exercises. The actual Razorpay result determines the outcome. The other six exercises simulate signals in the local integration. They do not alter Razorpay records. A held order can have a captured Test Mode payment even when Nexa has no confirmed ledger entry. Inspect the gateway before resolving any such case. Never pay again to clear a pending order.

## Optional webhooks

Local polling works without webhooks. Razorpay cannot deliver directly to localhost. Only if you have a controlled HTTPS receiver forwarding the exact webhook path, configure Test Mode events payment.captured and order.paid for `/api/razorpay/webhook`. Use a separate random webhook secret in Razorpay and Configure. Preserve raw bytes and X-Razorpay-Signature. Do not expose the full store or dashboard. See [webhook validation](https://razorpay.com/docs/webhooks/validate-test/).

## Offline verification

`.\start-razorpay.ps1 -Check` uses disposable databases and a local API fixture with dummy credentials. It tests normal Checkout, lost notifications across a sync worker restart, webhook-only processing, verified decline, dismissal, dashboard counts, invalid signatures, incorrect amounts and replays. It cannot verify the external account, hosted modal or external delivery. Use `.\start-nexa.bat --check` for simulator regression tests.
