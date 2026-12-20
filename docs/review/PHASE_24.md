# Phase 24 · Recovery console

Start `.\start-razorpay.ps1` in PowerShell. Open [TAEF](http://127.0.0.1:8082) and use the operator credential for review access or the viewer credential for monitoring.

## Demonstration

1. Place a standard order in Nexa. Watch the first order on the current transaction page in **Transaction flow**. Clear the transaction search and filters and return to page one to follow new orders.
2. Read the participant results and their trust at capture. The fusion card shows the current evidence batch and the decision recalculated at audit time. A historical order can be completed while a fresh calculation would wait. Inspect the timeline to explain the difference.
3. Switch on **Fault Injection Lab**, choose **Conflicting evidence** and complete a successful test payment. Compare the contradictory reports with the threshold and recorded state.
4. Select **Replay** or open **Audit & Fusion** on any historical order and choose **Replay**. Use Play, the scrubber, previous, next or the speed selector. Replay freezes the available timeline and uses fixed intervals. It never calls the payment or recovery action endpoints.
5. Open **Analytics** and compare standard and lab orders. Choose a time span and a bar to inspect orders. **Manual review** remains available to operators.

## Reading the values

- The diagram shows the latest report per participant. The weight column uses trust at capture multiplied by exp(−λ × age in seconds), with λ provided by the server. The confidence and threshold come from TAEF. The weight alone is not the final confidence.
- Overview counts cover the whole tenant. Extended analytics use the latest 100 transactions in the Nexa Razorpay launcher and refresh every 20 seconds while polling is enabled. Selectors apply within that sample. Orders predating lab labels can appear as standard.
- Automatic recovery counts transactions with a Nexa timeout or unknown payment event that were completed or compensated without a manual escalation. The denominator includes unresolved uncertain orders. Mean duration covers the first IN_DOUBT to automatic resolution.
- Escalation counts any recorded manual escalation. Conflict requires success and failure within a single evidence batch. The repeat counter counts logged checkout replays and notification replays. It cannot establish how many charges a gateway would otherwise have issued.
- Throughput counts registrations in the selected window divided by window hours, limited to the sample. It is not a capacity benchmark. Learned reliability is tenant-wide and last reported evidence indicates the most recent observation, not current network reachability.
- The existing Java simulator retains its five cases. Extended analytics use the shared Phase 22 schemas. Run `.\start-razorpay.ps1 -Check` for the disposable integration suite.
