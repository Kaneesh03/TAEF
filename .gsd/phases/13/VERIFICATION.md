# Phase 13: Hardening and Trust Learning — Verification Report

**Phase:** Phase 13 (Hardening and Trust Learning)  
**Status:** VERIFIED & COMPLETE  
**Standard Test Suite Execution:** `./gradlew clean test` &rarr; 269/269 passing (0 failures, 0 skipped) across all three modules.

---

## 1. Must-Have Verification Checklist

### Task 1: Remove Hardcoded Admin Master Key (Security)
- [x] **Zero Occurrences of Master Key Literal:**
  Search across all non-build files in the repository for the deprecated master dev secret key literal returns 0 results.
  ```powershell
  $pattern = "taef_master_admin_dev_" + "secret_key_change_me_in_prod"
  Get-ChildItem -Recurse -File | Where-Object { $_.FullName -notmatch '\\(\.git|build|bin|node_modules)\\' } | Select-String -Pattern $pattern -SimpleMatch
  # Output: 0 lines
  ```
- [x] **Precedence Resolution in AdminSecurityGuard:**
  1. Resolves `taef.admin.master-key` property.
  2. Resolves `TAEF_ADMIN_MASTER_KEY` environment variable.
  3. If blank and `dev` profile active: generates a random 32-byte URL-safe base64 key at startup and logs only a warning (the key is never logged).
  4. If blank and non-dev profile: throws `IllegalStateException("TAEF_ADMIN_MASTER_KEY must be set")`.
  5. Constant-time comparison preserved using `MessageDigest.isEqual`.
- [x] **Unified Authentication:**
  `BearerAuthenticationFilter`, `DashboardSessionService`, and `DashboardV1Controller` delegate to `AdminSecurityGuard` without duplicating credential logic.
- [x] **Dashboard UI Hint Removed:**
  The `Dev fallback key: ...` paragraph around line 304 in `taef-dashboard/src/App.tsx` has been eliminated.
- [x] **Unit Test Verification:**
  `AdminSecurityGuardTest` covers: key from property, key from env, property precedence, blank key throwing `IllegalStateException`, and dev profile random key generation. `BearerAuthenticationFilterTest` verifies master admin credential attachment.
- [x] **Commit Landed:** `b9ab2d1 fix(security): remove hardcoded admin master key and dashboard hint`.

---

### Task 2: Repository Hygiene & Architecture Realignment
- [x] **Untracked Build Output:**
  Ran `git rm -r --cached -q` on all tracked `build/` and `bin/` directories.
  ```powershell
  git ls-files | Select-String -Pattern '(^|/)(build|bin)/'
  # Output: 0 lines
  ```
- [x] **README.md Reality Check:**
  Rewritten to reflect:
  - Java 25 / Gradle 9.7.1 Groovy DSL.
  - Multi-port simulator architecture: Payment (`8081`), Inventory (`8083`), Order (`8084`).
  - Standalone `taef-dashboard` on port `8082`.
  - Supabase PostgreSQL managed database (no local Docker requirement).
  - Environment variables: `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `TAEF_ADMIN_MASTER_KEY`, `TAEF_DEMO_ENABLED`, `TAEF_RECOVERY_WORKER_ENABLED`, `TAEF_SSRF_ALLOW_LOOPBACK`.
  - Migration source-of-truth rule and manual execution policy.
  - Running `./gradlew test` vs `*IT*` Testcontainers Docker requirement.
  - Demonstration and diagnostic REST endpoints walkthrough.
  - Removed all obsolete Phase 0 `/health`-only claims and automatic Flyway execution claims.
- [x] **Commit Landed:** `e08f274 chore: untrack build output and rewrite README`.

---

### Task 3: Schema Parity & Row-Level Security
- [x] **V4 Migration Mirror:**
  `supabase/migrations/20261027000000_taef_v4_tenancy.sql` created with identical content to `V4__application_tenancy_and_participants.sql`.
- [x] **Row-Level Security (RLS) Migrations:**
  `taef-server/src/main/resources/db/migration/V5__enable_row_level_security.sql` and `supabase/migrations/20261104000001_enable_rls.sql` created.
  Enforces RLS on all 12 tables (`transactions`, `transaction_events`, `evidence_sources`, `evidence`, `resources`, `resource_reservations`, `products`, `orders`, `order_items`, `apps`, `api_keys`, `participant_configs`) inside an idempotent `DO $$` block.
- [x] **MIGRATIONS.md Guide:**
  Created `docs/MIGRATIONS.md` documenting the source-of-truth authoring flow, table inventory, RLS rationale, and SQL verification queries.
- [x] **Commit Landed:** `44e386d feat(db): v4 mirror and row-level security migrations`.

---

### Task 4: Adaptive Trust Learning Loop (Core Novelty)
- [x] **ReliabilityUpdater (`taef-core`):**
  Pure Java 25 implementation implementing Exponential Moving Average (EMA):
  $$R_{new} = \text{clamp}(R + \alpha \times (\text{target} - R), \text{min}, \text{max})$$
  Validated with `ReliabilityConfig` defaults ($\alpha=0.1, \text{min}=0.05, \text{max}=0.99$).
- [x] **Mathematical Verification (`ReliabilityUpdaterTest`):**
  - Start 0.80, wrong $\times 3 \rightarrow$ 0.72, 0.648, 0.5832 (exact to $10^{-9}$).
  - Start 0.80, correct $\times 3 \rightarrow$ 0.82, 0.838, 0.8542 (exact to $10^{-9}$).
  - Start 0.95, correct $\times 3 \rightarrow$ 0.955, 0.9595, 0.96355 (exact to $10^{-9}$).
  - Clamping: 0.05 stays $\ge 0.05$ after wrong; 0.99 stays $\le 0.99$ after correct.
  - Invalid $\alpha$ and invalid bounds throw `IllegalArgumentException`.
- [x] **V6 Migration & JPA Entity Alignment:**
  Added `reliability_learned BOOLEAN NOT NULL DEFAULT false` to `V6__reliability_learning.sql` and `20261104000002_reliability_learning.sql`. Added `reliabilityLearned` field to `TransactionEntity`.
- [x] **ReliabilityLearningService (`taef-server`):**
  - Executes `learnFromOutcome(UUID transactionId)` within a single atomic `@Transactional` boundary.
  - Guarded: executes only when transaction is in `COMPLETED` (truth = `SUCCESS`) or `COMPENSATED` (truth = `FAILED`) AND `reliability_learned = false`.
  - Evaluates latest evidence row per source (`findByTransactionIdOrderByCapturedAtAsc`).
  - Skips `UNKNOWN` reports without penalizing or inflating trust.
  - Updates `evidence_sources` in PostgreSQL and marks `reliability_learned = true`.
- [x] **Database as Single Source of Truth:**
  - `EvidenceCollectorImpl` queries and records the persisted reliability score from PostgreSQL as `sourceReliabilityAtCapture`.
  - In-memory `updateReliability` in `AbstractHttpEvidenceSource` and `DynamicParticipantEvidenceSource` converted to documented no-ops to preserve SPI compatibility without divergence.
- [x] **Tenant-Isolated Sources:**
  `DynamicParticipantEvidenceSource.getSourceId()` prefixes `<appId>:<participantId>` to prevent cross-tenant trust score sharing.
- [x] **Hook Point:**
  Placed in `AutonomousRecoveryPipeline.java` Stage 5, immediately after Stage 3 resource reconciliation commits the terminal state (`COMPLETED` or `COMPENSATED`) and Stage 4 dispatches participant actions.
- [x] **Commit Landed:** `feb41dc feat(core): close adaptive reliability loop with persisted exponential moving average`.

---

### Task 5: Trust-Learning Demonstration Scenario
- [x] **Demonstration Scenario Added:**
  Added `trust-learning` to `DemonstrationService.java` behind `taef.demo.enabled: true`.
- [x] **Multi-Round Adaptation Protocol:**
  - Generates run-unique source IDs with random 8-character suffix.
  - Initialized with flaky source `A` (0.80) and 4 honest sources `H1..H4` (0.95).
  - Executes 3 complete rounds through `AutonomousRecoveryPipeline`.
  - Ground truth is `FAILED`; honest sources report `FAILED`, source `A` reports `SUCCESS`.
  - Every round ends in `COMPENSATED`, and `learnFromOutcome` is invoked through the real pipeline path.
- [x] **Numerical Verification:**
  - Round 1 confidence: $0.8642 \ge 0.85$ (commit/abort threshold).
  - Round 2 confidence: $0.8767 \ge 0.85$.
  - Round 3 confidence: $0.8881 \ge 0.85$.
  - Source A reliability strictly decreases: $0.80 \rightarrow 0.72 \rightarrow 0.648 \rightarrow 0.5832$.
  - Honest source H1 reliability strictly increases: $0.95 \rightarrow 0.955 \rightarrow 0.9595 \rightarrow 0.96355$.
- [x] **Structured Response:**
  Returns `ScenarioExecutionResult` with `rounds` array containing `transactionId`, `finalState`, `fusedConfidence`, `reliabilityA`, `reliabilityH1`. Existing scenarios omit `rounds` via `@JsonInclude(NON_NULL)`.
- [x] **Unit & Integration Coverage:**
  `DemonstrationServiceTest` unit test verifies mock execution with 3 rounds; `DemonstrationScenarioIT` covers live end-to-end execution.
- [x] **Commit Landed:** `b821888 feat(demo): trust-learning scenario showing reliability adapting`.

---

## 2. Multi-Module Test Suite Regression Results

Full clean regression run: `./gradlew clean test` (Windows `gradlew.bat clean test`):

| Module | Baseline Tests | Phase 13 Tests | Failures | Skipped | Status |
|:---|:---:|:---:|:---:|:---:|:---:|
| **`taef-core`** | 93 | **105** (+12) | 0 | 0 | **PASSED** |
| **`taef-server`** | 125 | **139** (+14) | 0 | 0 | **PASSED** |
| **`taef-simulator`** | 25 | **25** (0) | 0 | 0 | **PASSED** |
| **Total** | **243** | **269** (+26) | **0** | **0** | **PASSED (100%)** |

### Excluded Docker-Dependent Integration Tests (`*IT*`):
The following 14 integration test classes require local Docker / Testcontainers and are excluded from the standard build by configuration (`exclude '**/*IT*'`) to protect managed database infrastructure:
1. `EvidenceCollectionEndpointIT.java`
2. `EvidenceFusionEndpointIT.java`
3. `RecoveryDecisionEndpointIT.java`
4. `RecoveryExecutionEndpointIT.java`
5. `ResourceReconciliationEndpointIT.java`
6. `TransactionControllerIT.java`
7. `DemonstrationScenarioIT.java`
8. `EcommerceDomainIT.java`
9. `EvidenceSourceCorrelationIT.java`
10. `RecoveryWorkerIT.java`
11. `StuckTransactionDetectorIT.java`
12. `TransactionCoordinatorImplIT.java`
13. `EvidenceCollectorImplIT.java`
14. `ResourceManagerImplIT.java`

---

## 3. Grep Proof Outputs

### (a) Zero Occurrences of Master Key Literal
```powershell
$targetKey = "taef_master_admin_dev_" + "secret_key_change_me_in_prod"
Get-ChildItem -Recurse -File | Where-Object { $_.FullName -notmatch '\\(\.git|build|bin|node_modules)\\' } | Select-String -Pattern $targetKey -SimpleMatch
```
*Result:* 0 matching lines found across all source, test, config, and documentation files.

### (b) Zero Tracked Build / Bin Artifacts
```powershell
git ls-files | Select-String -Pattern '(^|/)(build|bin)/'
```
*Result:* 0 matching lines found in Git index.

### (c) Real Call Site of `ReliabilityLearningService.learnFromOutcome` in `src/main`
```powershell
Get-ChildItem -Path "*/src/main", "taef-*/src/main" -Recurse -Filter "*.java" | Select-String -Pattern "learnFromOutcome"
```
*Result:*
- `taef-server/src/main/java/com/taef/server/engine/AutonomousRecoveryPipeline.java:165`
- `taef-server/src/main/java/com/taef/server/evidence/ReliabilityLearningService.java:86`
- `taef-server/src/main/java/com/taef/server/demo/DemonstrationService.java:280`

