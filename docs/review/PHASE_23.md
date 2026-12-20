# Phase 23 · Manual review

Run `.\start-razorpay.ps1` from the TAEF folder. The original dashboard at [127.0.0.1:8082](http://127.0.0.1:8082) accepts two credentials printed in the local terminal. The tenant credential is for viewing. The operator credential grants administrator privileges for this launch. Keep it private. Sign in again after a Java restart.

## Demonstration

1. Sign in as operator and select Nexa. Switch on the Fault Injection Lab and arm **Manual verification**, open Nexa and complete a Razorpay Test Mode payment.
2. Keep the receipt open. After escalation, choose the order in **Manual review** and inspect **Audit & Fusion**.
3. Enter a reason and click **Re-verify payment**. This checks the stored gateway order and amount independently of the exercise.
4. Use **Approve** for a verified capture or **Reject** for a verified failed payment. **Retry recovery** lets fresh evidence determine the direction. **Keep under review** records a note and leaves the order open.
5. A queued action reopens evidence collection. Follow the same order through the transaction list. Nexa updates the receipt after TAEF resolves the case. Review the last 100 actions under **Recent operator actions**.

A missing payment attempt is uncertain. Closing Checkout alone cannot justify rejection. Unavailable evidence, mismatched payments, existing delivery attempts, ledger entries or inconsistent reservations block resolution. Investigate those cases separately. No action issues a charge or refund.

## Implementation and checks

The local Razorpay launcher uses the shared Phase 22 PostgreSQL database. The dashboard adapter authenticates the operator through TAEF, then records the review, Nexa handoff and TAEF reopening in one database transaction. The ordinary recovery worker performs evidence fusion and participant delivery. Retry counts before reopening are retained in taef22.operator_reviews. The shared operator account is recorded as admin. It does not identify individual staff.

Run `.\start-razorpay.ps1 -Check` for isolated fixtures. Run `.\start-razorpay.ps1 -CheckSupabase` to migrate and check both roles without resolving stored cases.
