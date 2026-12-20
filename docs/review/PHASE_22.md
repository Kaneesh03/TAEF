# Phase 22 · Persistent Razorpay test demo

Use the same Windows account and the same Razorpay Test Mode account on every launch. Keep the integrated Nexa folder beside the TAEF project. The launcher reads the existing TAEF .env session pooler settings for project xdpwxbywobypaazjsxtf. The database password stays on the server. Never copy it into browser variables or Git. Keep the keys in Windows credential protection as described in [Phase 21](PHASE_21.md).

## Start and verify

Run these commands separately from the TAEF folder. The first one initializes or checks the cloud schemas, verifies a dashboard login and reads the catalogue before stopping. The second starts the interactive demo.

```powershell
.\start-razorpay.ps1 -CheckSupabase
.\start-razorpay.ps1
```

Open [TAEF](http://127.0.0.1:8082) and sign in with the tenant credential shown in the terminal. Keep it private. Use **Open Nexa** in that browser. Allow time for database startup and the storefront build. A network connection to the Supabase session pooler is required.

## Demonstrate recovery

1. Switch on **Fault Injection Lab** and select **Timeout after payment** and place a successful Test Mode order. Save its order number.
2. While the order is still processing, stop the launcher with Ctrl+C. Wait for shutdown, then run the same launcher again. The normal polling window is about 15 seconds. If confirmation already finished, this demonstrates history retention.
3. Sign in again, locate the order number and open **Audit & Fusion**. Check the recorded state, retry history, stock and ledger charge count. Never pay again to recover an order.

The launcher restarts a stopped Java server or Nexa sync worker while it remains active. Restart the launcher manually after a full shutdown or machine restart. Dashboard sessions can expire when Java restarts. Durable order and transaction IDs survive. Pending orders use the original gateway order for read-only verification. A late capture during active recovery can supply missing evidence. Escalated cases stay with the operator. A transaction that never reached a stored payment attempt cannot be recovered as a confirmed payment automatically.

## Storage and reset

The dedicated taef22 schema contains Flyway-managed transaction history and tenants. nexa22 contains orders, stock, payment attempts, ledger entries and a Windows-protected tenant credential. The launcher seeds products once. The existing public tables remain separate. Prior disposable demo orders are not imported. For a shared deployment replace the local demo's database owner connection with separate restricted service roles.

Stop the launcher before requesting a fresh demo. Run `.\start-razorpay.ps1 -ResetDemo` and type **ARCHIVE** only when intended. Both schemas are renamed together with the same timestamp. The next launch creates fresh ones. Archived data still occupies space and contains order details. Razorpay Test Mode history stays in Razorpay.

## Isolated tests

`.\start-razorpay.ps1 -Check` runs disposable PostgreSQL and a local gateway fixture. It covers the nine exercises, lost confirmation across Java and sync worker restarts, webhook-only processing, late capture, replay protection, stock and dashboard consistency. The separate Java simulator still uses temporary storage. No live funds or hosted gateway are needed for these checks.
