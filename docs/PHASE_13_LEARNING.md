# TAEF Phase 13 — Hardening and Adaptive Trust Learning Architecture Guide

## 1. Executive Overview & Problem Statement

### 1.1 Transitioning from Static Weights to Closed-Loop Trust Learning
Throughout Phases 1 through 12, TAEF established an evidence-driven recovery engine utilizing Dempster-Shafer theory with conflict resolution. However, participant reliability scores remained essentially static:
1. **Unclosed Trust Loop:** When participants submitted evidence, their assigned reliability scores were static or mutated only in transient memory across single HTTP requests. If a participant consistently lied, hung, or misreported transaction states, the system never permanently learned from those mistakes.
2. **Hardcoded Credential Fallback:** A hardcoded dev master secret string existed in source files and was even displayed in the monitoring dashboard UI as a helper text, presenting a security vulnerability in non-development deployments.
3. **Repository Cleanliness & Misaligned Specs:** Ephemeral compilation outputs (`build/`, `bin/`) had leaked into version control, and the root `README.md` described an obsolete single-port architecture rather than the multi-port simulator, standalone Vite dashboard, and Supabase PostgreSQL infrastructure.
4. **Database Defense-in-Depth:** While multi-tenant isolation was enforced at the Spring application layer via `BearerAuthenticationFilter` and `TenantContext`, database tables lacked PostgreSQL Row-Level Security (RLS), leaving data exposed if client roles accessed the database directly.

### 1.2 Phase 13 Objectives & Architectural Solutions
Phase 13 hardens TAEF into an adaptive, production-grade middleware platform:
- **Security Key Resolution (`AdminSecurityGuard`):** Complete elimination of hardcoded secrets. Master keys are resolved strictly from configuration properties (`taef.admin.master-key`) or environment variables (`TAEF_ADMIN_MASTER_KEY`). In development (`dev` profile), a cryptographically secure random 32-byte URL-safe base64 key is generated at startup; in production, missing keys trigger a strict startup failure (`IllegalStateException`).
- **PostgreSQL Row-Level Security (`V5__enable_row_level_security.sql`):** RLS is enabled across all 12 core tables inside an idempotent `DO $$` migration block, preventing untrusted PostgreSQL roles from reading or writing tenant records.
- **Pure Java Adaptive Trust Engine (`ReliabilityUpdater`):** An Exponential Moving Average (EMA) algorithm with parameter clamping ensures robust, bounded, and mathematically sound reliability updates.
- **Persisted Single Source of Truth (`ReliabilityLearningService`):** Participant reliability is read directly from PostgreSQL during evidence collection and written back to `evidence_sources` upon terminal transaction outcome verification. In-memory mutations are deprecated.
- **Confirmation-Bias Immune Hook Point:** Learning executes exclusively at Stage 5 of the `AutonomousRecoveryPipeline`, after resource reconciliation verifies ground truth against actual database states.

---

## 2. Mathematical Formulation of Adaptive Trust Learning

### 2.1 The Exponential Moving Average (EMA) Update Rule
Participant reliability $R \in [\text{min}, \text{max}]$ represents the statistical probability that a participant's reported state reflects ground truth. When a transaction reaches a terminal, verified outcome, each participating source's reliability is updated using the Exponential Moving Average rule:

$$R_{new} = \text{clamp}\Big(R_{old} + \alpha \cdot (\text{target} - R_{old}), \; R_{min}, \; R_{max}\Big)$$

Where:
- $R_{old}$: The reliability score of the evidence source at the time evidence was captured.
- $\alpha \in (0, 1]$: The learning rate (configured via `ReliabilityConfig`, default $\alpha = 0.10$). A value of $0.10$ provides smooth, stable convergence while dampening transient network jitter.
- $\text{target} \in \{0.0, 1.0\}$: Ground truth outcome.
  - $\text{target} = 1.0$ if the participant's evidence matched verified transaction outcome (`SUCCESS` for `COMPLETED`, `FAILED` for `COMPENSATED`).
  - $\text{target} = 0.0$ if the participant's evidence contradicted verified outcome.
- $R_{min}$: Minimum allowable reliability (default $0.05$), ensuring no participant is ever assigned absolute zero weight, which would permanently preclude redemption.
- $R_{max}$: Maximum allowable reliability (default $0.99$), preventing dogmatic certainty ($1.0$), which would cause mathematical division by zero in Dempster-Shafer conflict denominators.
- $\text{clamp}(x, a, b) = \max(a, \min(b, x))$.

```mermaid
flowchart LR
    subgraph Evidence Evaluation
        E[Observed Evidence] --> CMP{Matches Ground Truth?}
        CMP -->|Yes| T1["target = 1.0"]
        CMP -->|No| T0["target = 0.0"]
        CMP -->|UNKNOWN| IGN[Skip Learning]
    end

    subgraph EMA Calculation
        T1 & T0 --> EMA["Delta = α × (target - R_old)"]
        EMA --> ADD["R_candidate = R_old + Delta"]
        ADD --> CLP["clamp(R_candidate, 0.05, 0.99)"]
        CLP --> DB[(evidence_sources)]
    end
```

---

### 2.2 Worked Numerical Verification Tables

#### Table 1: Flaky or Malicious Source ($R_0 = 0.80$, Target = $0.0$, $\alpha = 0.10$)
In this scenario, a participant reports success while the transaction actually aborted and compensated. Ground truth is $\text{target} = 0.0$.

| Round | Prior Reliability ($R_{old}$) | Target | Error $(\text{target} - R_{old})$ | Adjustment $(\alpha \cdot \text{Error})$ | Unclamped $R$ | Final Clamped $R_{new}$ |
|:---:|:---:|:---:|:---:|:---:|:---:|:---:|
| **1** | $0.800000$ | $0.0$ | $-0.800000$ | $-0.080000$ | $0.720000$ | **$0.720000$** |
| **2** | $0.720000$ | $0.0$ | $-0.720000$ | $-0.072000$ | $0.648000$ | **$0.648000$** |
| **3** | $0.648000$ | $0.0$ | $-0.648000$ | $-0.064800$ | $0.583200$ | **$0.583200$** |

*Result:* The faulty source experiences continuous, compounding penalization, dropping by over 27% across three incorrect rounds.

---

#### Table 2: Honest Developing Source ($R_0 = 0.80$, Target = $1.0$, $\alpha = 0.10$)
In this scenario, an honest participant accurately corroborates the transaction outcome across three rounds. Ground truth is $\text{target} = 1.0$.

| Round | Prior Reliability ($R_{old}$) | Target | Error $(\text{target} - R_{old})$ | Adjustment $(\alpha \cdot \text{Error})$ | Unclamped $R$ | Final Clamped $R_{new}$ |
|:---:|:---:|:---:|:---:|:---:|:---:|:---:|
| **1** | $0.800000$ | $1.0$ | $+0.200000$ | $+0.020000$ | $0.820000$ | **$0.820000$** |
| **2** | $0.820000$ | $1.0$ | $+0.180000$ | $+0.018000$ | $0.838000$ | **$0.838000$** |
| **3** | $0.838000$ | $1.0$ | $+0.162000$ | $+0.016200$ | $0.854200$ | **$0.854200$** |

*Result:* The honest source steadily gains trust, crossing the $0.85$ confidence threshold.

---

#### Table 3: Established Highly Reliable Source ($R_0 = 0.95$, Target = $1.0$, $\alpha = 0.10$)
In this scenario, an already highly trusted participant continues to report accurate outcomes. Ground truth is $\text{target} = 1.0$.

| Round | Prior Reliability ($R_{old}$) | Target | Error $(\text{target} - R_{old})$ | Adjustment $(\alpha \cdot \text{Error})$ | Unclamped $R$ | Final Clamped $R_{new}$ |
|:---:|:---:|:---:|:---:|:---:|:---:|:---:|
| **1** | $0.950000$ | $1.0$ | $+0.050000$ | $+0.005000$ | $0.955000$ | **$0.955000$** |
| **2** | $0.955000$ | $1.0$ | $+0.045000$ | $+0.004500$ | $0.959500$ | **$0.959500$** |
| **3** | $0.959500$ | $1.0$ | $+0.040500$ | $+0.004050$ | $0.963550$ | **$0.963550$** |

*Result:* Diminishing marginal returns ensure that high-reliability sources approach asymptote $0.99$ without overshooting.

---

#### Table 4: Boundary Clamping Enforcement ($R_{min} = 0.05, R_{max} = 0.99$)

| Initial Reliability | Target | Calculated Unclamped $R$ | Applied Clamping Rule | Persisted $R_{new}$ |
|:---:|:---:|:---:|:---:|:---:|
| $0.050000$ | $0.0$ | $0.045000$ | $\max(0.05, 0.045)$ | **$0.050000$** |
| $0.985000$ | $1.0$ | $0.986500$ | $\min(0.99, 0.9865)$ | **$0.986500$** |
| $0.990000$ | $1.0$ | $0.991000$ | $\min(0.99, 0.991)$ | **$0.990000$** |

---

## 3. The Ground Truth vs. Fusion Decision Dilemma (Avoiding Confirmation Bias)

### 3.1 The Pathology of Self-Reinforcing Fusion Loops
A foundational flaw in naive adaptive trust systems is updating participant weights based on the engine's *own fused decision*:

```mermaid
flowchart TD
    subgraph Defective Architecture: Self-Reinforcing Loop
        E1[Faulty Evidence] --> FUS[Evidence Fusion Engine]
        FUS --> DEC[Internal Decision: COMMIT]
        DEC -.->|Update weights against decision| UPD[Inflate Faulty Source Trust]
        UPD -.->|Higher Weight Next Time| E1
    end
    style Defective Architecture: Self-Reinforcing Loop fill:#ffebee,stroke:#c62828
```

If an engine updates trust against its own intermediate output:
1. If a colluding or misconfigured cluster of participants sways an ambiguous transaction to `COMMIT`, the engine would reward those faulty participants for "matching" its decision.
2. In subsequent transactions, the corrupted participants carry higher weights, making incorrect decisions even more likely.
3. This creates positive feedback (confirmation bias), mathematically guaranteeing eventual failure.

### 3.2 The TAEF Grounding Architecture: Learning from Verified State
TAEF strictly prevents confirmation bias by decoupling the fusion decision from the learning target. Learning occurs **only after resource reconciliation and transaction finalization**:

```mermaid
sequenceDiagram
    autonumber
    participant AP as AutonomousRecoveryPipeline
    participant EC as EvidenceCollector
    participant FE as TrustAdaptiveFusionEngine
    participant RR as ResourceReconciliationService
    participant TX as TransactionRepository
    participant RL as ReliabilityLearningService
    participant DB as PostgreSQL (evidence_sources)

    Note over AP,DB: Stage 1: Evidence Collection
    AP->>EC: collectEvidence(txId)
    EC->>DB: Query persisted reliability score
    DB-->>EC: Current R_score (Source of Truth)
    EC-->>AP: EvidenceSet (records sourceReliabilityAtCapture)

    Note over AP,DB: Stage 2: Decision Generation
    AP->>FE: fuse(evidenceSet)
    FE-->>AP: RecoveryDecision (Hypothesis: COMMIT or ABORT)

    Note over AP,DB: Stage 3: Ground Truth Verification
    AP->>RR: reconcile(txId, decision)
    RR->>RR: Inspect physical DB rows, inventory locks, payment captures
    RR->>TX: Transition state to COMPLETED or COMPENSATED
    TX-->>AP: State persisted & committed

    Note over AP,DB: Stage 4: Participant Actions
    AP->>AP: Dispatch recovery actions (if any)

    Note over AP,DB: Stage 5: Closed-Loop Trust Adaptation
    rect rgb(232, 245, 233)
    AP->>RL: learnFromOutcome(txId)
    RL->>TX: Verify state == COMPLETED || COMPENSATED
    RL->>RL: Ground Truth = (COMPLETED ? SUCCESS : FAILED)
    RL->>DB: Update source reliability via EMA
    RL->>TX: Set reliability_learned = true
    end
```

### 3.3 Exclusion of Ambiguous Observations
When a participant returns `UNKNOWN` (e.g. network timeout or read timeout during inquiry):
- The participant did not provide a verifiable claim of success or failure.
- Treating `UNKNOWN` as a lie would unfairly penalize participants during transient network hiccups.
- Treating `UNKNOWN` as truth would reward non-responsive participants.
- **TAEF Rule:** `ReliabilityLearningService` explicitly filters out `TransactionState.UNKNOWN` observations, maintaining neutrality without modifying the score.

---

## 4. Multi-Tenant Source Isolation & PostgreSQL Row-Level Security

### 4.1 Tenant-Scoped Evidence Source IDs
In a multi-tenant middleware environment, different applications may interact with distinct participant implementations or distinct endpoints. If tenant $T_1$ registers a flaky participant named `payment-gateway`, this must never degrade the reliability of tenant $T_2$'s healthy `payment-gateway`.

TAEF enforces strict tenant namespacing in `DynamicParticipantEvidenceSource.getSourceId()`:
$$\text{sourceId} = \text{appId} + \text{":"} + \text{participantId}$$

When reliability scores are updated in `evidence_sources`, the primary key `source_id` is automatically scoped to the tenant application.

---

### 4.2 Row-Level Security (RLS) Architecture & Threat Model

In Flyway migration `V5__enable_row_level_security.sql` and its Supabase mirror `20261104000001_enable_rls.sql`, RLS is enabled across all 12 system tables:

```sql
DO $$
DECLARE
    tbl text;
    tables text[] := ARRAY[
        'transactions',
        'transaction_events',
        'evidence_sources',
        'evidence',
        'resources',
        'resource_reservations',
        'products',
        'orders',
        'order_items',
        'apps',
        'api_keys',
        'participant_configs'
    ];
BEGIN
    FOREACH tbl IN ARRAY tables LOOP
        IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = 'public' AND table_name = tbl) THEN
            EXECUTE format('ALTER TABLE public.%I ENABLE ROW LEVEL SECURITY;', tbl);
        END IF;
    END LOOP;
END $$;
```

#### The Two-Tier Security Rationale
1. **Application Connection (`postgres` role / DB Owner):**
   - The Spring Boot middleware connects to Supabase PostgreSQL using the service credentials (`postgres`).
   - In PostgreSQL, superusers and table owners inherently bypass RLS policies (`BYPASSRLS`). The backend service retains full administrative query capability required for coordinator pipelines and cross-participant reconciliation.
2. **Untrusted Client Roles (`anon`, `authenticated`):**
   - Supabase exposes direct Data API endpoints (PostgREST) to frontend clients using `anon` and `authenticated` roles.
   - Enabling RLS with **zero default permissive policies** ensures that any unauthorized or direct PostgREST HTTP query to the database receives an empty result set (0 rows) or an authorization error.
   - This provides defense-in-depth: even if a database URL or client key is leaked, no external client can inspect transactions, evidence sources, or API key hashes directly through the Supabase REST gateway.

---

## 5. Viva Voce Q&A — Examination Defense

### Q1: Why did TAEF transition from static participant trust scores to adaptive Exponential Moving Average (EMA), and how does the engine prevent single-transaction volatility?
**Answer:**  
In distributed transaction recovery, participant reliability is not a static constant. Microservices degrade over time due to resource exhaustion, network partitioning, or unhandled software regressions. If trust weights remain static, the engine cannot adapt when an historically reliable participant begins returning false or stale states.

TAEF implements an Exponential Moving Average (EMA) formulation:
$$R_{new} = \text{clamp}(R_{old} + \alpha \cdot (\text{target} - R_{old}), \; R_{min}, \; R_{max})$$

To prevent single-transaction volatility (e.g. transient network timeouts or brief hiccups permanently destroying a participant's credibility), the learning rate $\alpha$ is bounded (default $\alpha = 0.10$). An $\alpha$ of $0.10$ requires multiple consecutive deviations before trust drops significantly (e.g. $0.80 \rightarrow 0.72 \rightarrow 0.648 \rightarrow 0.5832$). Furthermore, reliability is clamped to a floor of $0.05$, ensuring a participant is never assigned zero weight and can rehabilitate over time through consistent, verified performance.

---

### Q2: Why MUST trust adaptation occur *after* resource reconciliation (Stage 5) rather than immediately following evidence fusion (Stage 2)? What is confirmation bias in distributed evidence fusion?
**Answer:**  
Updating participant trust immediately after evidence fusion creates a catastrophic mathematical feedback loop known as **confirmation bias**. 

In Stage 2, the Dempster-Shafer fusion engine generates an *unverified hypothesis* based on collected participant evidence. If the engine used this hypothesis as the learning target, any incorrect majority decision would reward the faulty participants for agreeing with the engine. Over time, faulty or compromised participants would artificially inflate their own trust weights, progressively poisoning future decisions.

By placing `ReliabilityLearningService` at **Stage 5**, after `ResourceReconciliationService` has executed in Stage 3:
1. Ground truth is derived exclusively from verified physical state transitions committed to the database (`COMPLETED` $\implies$ ground truth is `SUCCESS`; `COMPENSATED` $\implies$ ground truth is `FAILED`).
2. Participants are judged against objective reality, completely eliminating self-reinforcing confirmation loops.

---

### Q3: How does the system handle `UNKNOWN` or timed-out participant observations during the learning phase? Why not penalize them as failures?
**Answer:**  
When an external participant times out or returns `UNKNOWN`, it signals an inability to observe or report the state; it does **not** assert that the transaction succeeded or failed. 

If TAEF penalized `UNKNOWN` as a failure, a transient network blip on a healthy service would arbitrarily degrade its reliability score. Conversely, if TAEF treated `UNKNOWN` as a success, unresponsive services would be rewarded. 

`ReliabilityLearningService` explicitly inspects `latestEvidence.getReportedState()`. If the reported state is `TransactionState.UNKNOWN`, the participant is skipped during that learning cycle. Its score remains unchanged, ensuring statistical neutrality while allowing non-ambiguous participants to be accurately updated.

---

### Q4: What prevents a malicious tenant from manipulating or degrading the trust score of shared participant adapters used by other tenants?
**Answer:**  
Multi-tenant trust score pollution is prevented through **tenant-scoped composite identifiers** in `DynamicParticipantEvidenceSource`. 

Instead of registering participants with generic global IDs such as `"payment-service"`, the source identifier is dynamically generated as:
$$\text{sourceId} = \text{appId} + \text{":"} + \text{participantId}$$

When `ReliabilityLearningService` updates the `evidence_sources` table in PostgreSQL, the update query targets the exact composite key `(app_id, source_id)`. Even if Tenant A repeatedly aborts transactions with its own mock payment service, the resulting trust score degradation is strictly confined to `tenant_a:payment-service`. Tenant B's `tenant_b:payment-service` remains completely untouched.

---

### Q5: What is the security rationale for enabling PostgreSQL Row-Level Security (RLS) on all tables if the backend Spring Boot service connects as a superuser/owner that bypasses RLS?
**Answer:**  
Enabling RLS provides **defense-in-depth against data exfiltration through secondary data access pathways**.

Modern cloud databases like Supabase automatically expose PostgREST HTTP APIs and Realtime WebSocket channels alongside standard JDBC. These direct APIs authenticate external requests using anonymous (`anon`) or user (`authenticated`) roles. If RLS is disabled, anyone possessing the project's public client key could query sensitive tables (`transactions`, `api_keys`, `evidence`) directly via HTTP, bypassing Spring Boot's application-layer filters entirely.

By enabling RLS with no public permissive policies:
1. The backend Spring Boot service continues to function unhindered because the `postgres` superuser/role has `BYPASSRLS`.
2. Any untrusted direct connection or leaked client token attempting to query the Supabase REST endpoint receives an empty result set (0 rows), preventing unauthorized data access.

---

### Q6: In the `trust-learning` 3-round demonstration scenario, why does the fused decision confidence actually *increase* across rounds even while a conflicting source continues to report contrary evidence?
**Answer:**  
In the `trust-learning` demonstration, 4 honest participants report `FAILED` (starting at $R = 0.95$) while 1 faulty participant reports `SUCCESS` (starting at $R = 0.80$). Ground truth across all 3 rounds is `FAILED`, leading to `COMPENSATED`.

Across rounds:
- **Round 1:** Faulty source $A$ has $R = 0.80$; honest sources $H_1..H_4$ have $R = 0.95$. The fused confidence for `FAILED` is $0.8642$.
- **Round 2:** Stage 5 has penalized $A$ ($0.80 \rightarrow 0.72$) and rewarded honest sources ($0.95 \rightarrow 0.955$). Conflicting evidence weight drops while corroborating evidence weight grows. Fused confidence increases to $0.8767$.
- **Round 3:** Stage 5 penalizes $A$ further ($0.72 \rightarrow 0.648$) and rewards honest sources ($0.955 \rightarrow 0.9595$). Fused confidence increases to $0.8881$.

Because Dempster-Shafer fusion incorporates evidence conflict discounting, as the conflicting participant's reliability $R_A$ decays towards $0.05$, its conflicting mass shrinks. The system becomes increasingly confident in the true consensus, mathematically illustrating how adaptive learning progressively insulates the transaction coordinator from deceptive participants.

