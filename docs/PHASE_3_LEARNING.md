# Phase 3 Learning Guide: Trust-Adaptive Evidence Fusion Engine

---

## 1. Executive Summary & What Phase 3 Does

In **Phase 1**, we built transaction state persistence and coordinator lifecycle management.
In **Phase 2**, we built the sensory collector layer that queries heterogeneous external sources (Payment, Order, Inventory) and persists their raw observations in PostgreSQL.

**Phase 3 builds the brain of TAEF: The Trust-Adaptive Evidence Fusion Engine.**

When a transaction is in an ambiguous state (such as `IN_DOUBT`), multiple independent services may have conflicting, stale, or incomplete reports. The Fusion Engine takes these collected pieces of empirical evidence and deterministically fuses them into a **calibrated confidence distribution over candidate transaction states** (`SUCCESS`, `FAILED`, `UNKNOWN`).

Crucially, the Fusion Engine:
- **Weights evidence by historical source reliability** ($R$).
- **Decays evidence weight dynamically over elapsed time** ($\Delta t$).
- **Rewards corroboration across distinct, independent sources** ($k$) with sub-linear logarithmic scaling.
- **Normalizes state scores** into true probability-like confidence values summing to $1.0$.
- **Remains 100% deterministic and explainable** &mdash; zero black-box machine learning, zero arbitrary majority voting.

---

## 2. Why Phase 3 is Necessary in Distributed Systems

In distributed transactions, network partitions and timeouts create the classic "In-Doubt" dilemma:
1. *Did the payment gateway charge the credit card before dropping the TCP connection?*
2. *Did the order system commit the order?*
3. *Did inventory release or hold the stock?*

Naïve distributed systems resort to:
- **Blind retry**: Can lead to double charges or duplicate inventory reservations.
- **Blind compensation**: Reversing a payment that was never taken or canceling an order that actually succeeded.
- **Simple majority voting**: Treats an unreliable, cached inventory report with equal weight as a cryptographic bank receipt.

TAEF eliminates this ambiguity through **Trust-Adaptive Fusion**:
Instead of equal voting, evidence is mathematically weighted by **who said it** (reliability), **when they observed it** (recency), and **how many independent parties verify it** (corroboration).

---

## 3. What Changed from Phase 2 to Phase 3

| Aspect | Phase 2 Baseline | Phase 3 Implementation |
|---|---|---|
| **taef-core** | Interface `FusionEngine` and model `FusionResult` were uninstantiated contracts. | Created `FusionConfig` and `TrustAdaptiveFusionEngine` (deterministic mathematical engine). |
| **Evidence Processing** | Evidence was only gathered and stored in PostgreSQL. | Evidence is loaded from PostgreSQL, translated to domain models, and mathematically fused. |
| **taef-server** | Only supported `POST /transactions/{id}/evidence/collect`. | Added `FusionEngineConfig`, `EvidenceFusionService`, and `GET /transactions/{id}/evidence/fusion`. |
| **Test Suite** | 46 tests passing across `taef-core` and `taef-server`. | **69 tests passing** (23 new unit, benchmark, and integration tests added). |
| **Decision Logic** | No evaluation or confidence calculation. | Complete normalized confidence distribution computed per transaction. |

---

## 4. Architecture & System Flow Diagrams

### 4.1 ASCII Architecture Diagram

```
+---------------------------------------------------------------------------------------------------+
|                                        TAEF SERVER (:8080)                                        |
|                                                                                                   |
|   Client HTTP Request                                                                             |
|          |                                                                                        |
|          v                                                                                        |
|   +-------------------------------------------------------------------------------------------+   |
|   | TransactionController                                                                     |   |
|   |   GET /transactions/{id}/evidence/fusion                                                  |   |
|   +-------------------------------------------------------------------------------------------+   |
|          |                                                                                        |
|          v (delegates to application service)                                                     |
|   +-------------------------------------------------------------------------------------------+   |
|   | EvidenceFusionService (Spring @Service)                                                   |   |
|   |   1. Validates transaction exists via TransactionRepository                               |   |
|   |   2. Loads List<EvidenceEntity> from EvidenceRepository                                   |   |
|   |   3. Maps Entity -> core Evidence domain objects                                          |   |
|   |   4. Invokes FusionEngine.fuse(evidenceList)                                              |   |
|   +-------------------------------------------------------------------------------------------+   |
|          |                                                    |                                   |
|          | Read Evidence Entities                             | Passes core Evidence models       |
|          v                                                    v                                   |
|   +----------------------------+                      +---------------------------------------+   |
|   | PostgreSQL Database        |                      | TAEF CORE (Framework-Agnostic)        |   |
|   |  - transactions table      |                      |                                       |   |
|   |  - evidence table          |                      | +-----------------------------------+ |   |
|   |  - evidence_sources table  |                      | | TrustAdaptiveFusionEngine         | |   |
|   +----------------------------+                      | |  implements FusionEngine          | |   |
|                                                       | +-----------------------------------+ |   |
|                                                       |   - Uses FusionConfig (lambda, beta)  |   |
|                                                       |   - Recency decay: exp(-lambda * dt)  |   |
|                                                       |   - Corroboration: 1 + beta*ln(1 + k) |   |
|                                                       |   - Normalization: score / sum(scores)|   |
|                                                       |                  |                    |   |
|                                                       |                  v                    |   |
|                                                       |        Produces FusionResult          |   |
|                                                       +---------------------------------------+   |
+---------------------------------------------------------------------------------------------------+
```

### 4.2 ASCII Sequence Diagram (End-to-End Runtime Flow)

```
Client               TransactionController       EvidenceFusionService      PostgreSQL         TrustAdaptiveFusionEngine
  |                            |                           |                    |                          |
  |-- GET /.../fusion -------->|                           |                    |                          |
  |                            |-- fuseTransaction(txId) ->|                    |                          |
  |                            |                           |-- existsById(id) ->|                          |
  |                            |                           |<- true ------------|                          |
  |                            |                           |                    |                          |
  |                            |                           |-- findByTxId() --->|                          |
  |                            |                           |<- List<Entity> ----|                          |
  |                            |                           |                    |                          |
  |                            |                           | [Map to List<Evidence>]                       |
  |                            |                           |                                               |
  |                            |                           |-- fuse(evidenceList, now) ------------------->|
  |                            |                           |                                               |
  |                            |                           |                   [1. Group by state]         |
  |                            |                           |                   [2. Deduplicate by sourceId]|
  |                            |                           |                   [3. Apply exp(-lambda*dt)]  |
  |                            |                           |                   [4. Apply 1+beta*ln(1+k)]   |
  |                            |                           |                   [5. Normalize scores]       |
  |                            |                           |                                               |
  |                            |                           |<- FusionResult(decidedState, conf, scores) ---|
  |                            |                           |                                               |
  |                            |<- FusionExecutionResult --|                                               |
  |<- 200 OK (FusionResponse) -|                           |                                               |
```

---

## 5. Every New Class, Interface, & Method Introduced

### In `taef-core`:

#### 1. `FusionConfig.java` (`com.taef.core.engine`)
- **Type**: Record (immutable configuration carrier).
- **Fields**:
  - `double lambda`: Exponential recency decay rate per second (default: `0.01`).
  - `double beta`: Corroboration bonus scaling parameter (default: `0.5`).
- **Validation**: Rejects negative, NaN, or infinite parameter values.

#### 2. `TrustAdaptiveFusionEngine.java` (`com.taef.core.engine`)
- **Type**: Domain class implementing `FusionEngine`.
- **Constructors**:
  - `TrustAdaptiveFusionEngine()`: Uses `FusionConfig.DEFAULT`.
  - `TrustAdaptiveFusionEngine(FusionConfig config)`: Custom configuration.
- **Methods**:
  - `FusionResult fuse(List<Evidence> evidenceList)`: Fuses relative to `Instant.now()`.
  - `FusionResult fuse(List<Evidence> evidenceList, Instant referenceTime)`: Deterministic fusion relative to an explicit reference timestamp for reproducible evaluation and tests.
  - `FusionConfig getConfig()`: Getter for active configuration.
  - `boolean isMoreRecent(Evidence a, Evidence b)`: Helper for source-level deduplication.

### In `taef-server`:

#### 3. `FusionEngineConfig.java` (`com.taef.server.config`)
- **Type**: `@Configuration` class.
- **Beans**:
  - `@Bean FusionConfig fusionConfig(...)`: Injects externalized properties `taef.fusion.lambda` (default: 0.01) and `taef.fusion.beta` (default: 0.5).
  - `@Bean FusionEngine fusionEngine(FusionConfig config)`: Instantiates `TrustAdaptiveFusionEngine` as a singleton Spring bean.

#### 4. `EvidenceFusionService.java` (`com.taef.server.engine`)
- **Type**: `@Service` class.
- **Dependencies**: `EvidenceRepository`, `TransactionRepository`, `FusionEngine`.
- **Methods**:
  - `FusionExecutionResult fuseTransactionEvidence(String transactionId)`: Validates transaction existence, loads database evidence entities, translates them into `taef-core` `Evidence` models, and invokes `fusionEngine.fuse(...)`.
  - `FusionExecutionResult`: Internal record carrying `transactionId`, `fusionResult`, and `evidenceCount`.

#### 5. `TransactionController.java` (Updated)
- **New Endpoint**:
  - `GET /transactions/{id}/evidence/fusion`
- **New DTO Record**:
  - `record FusionResponse(String transactionId, ReportedState decidedState, double confidence, Map<ReportedState, Double> scoresByState, int evidenceCount)`

---

## 6. Detailed Explanation of the Mathematical Formula

### The Master Fusion Formula

$$\text{Confidence}(S) = \frac{\text{RawScore}(S)}{\sum_{S' \in \text{States}} \text{RawScore}(S')}$$

Where for each candidate state $S \in \{\text{SUCCESS}, \text{FAILED}, \text{UNKNOWN}\}$:

$$\text{RawScore}(S) = \left( \sum_{src \in \text{Sources}(S)} R(src) \cdot \text{Decay}(\Delta t_{src}) \right) \cdot \text{Corroboration}(k_S)$$

---

### Component 1: Source Reliability ($R(src)$)
- Value captured in `evidence.reliability_at_capture` (bounded between $0.0$ and $1.0$).
- High-trust sources (e.g., direct banking ledger with $R = 0.95$) carry far greater initial weight than peripheral loggers ($R = 0.50$).

### Component 2: Recency Decay ($\text{Decay}(\Delta t) = e^{-\lambda \Delta t}$)
- **$\Delta t$**: Elapsed time in **seconds** between the evidence timestamp and the reference observation time:
  $$\Delta t = \max\left(0, \frac{\text{referenceTime} - \text{evidenceTimestamp}}{1000}\right)$$
- **$\lambda$ (Lambda)**: The decay rate per second.
  - With default $\lambda = 0.01$:
    - At $\Delta t = 0\text{ s}$: $e^0 = 1.000$ (100% weight).
    - At $\Delta t = 69.3\text{ s}$: $e^{-0.693} \approx 0.500$ (Half-life).
    - At $\Delta t = 300\text{ s}$ (5 mins): $e^{-3.0} \approx 0.0498$ (Only 5% weight remaining).
- **Future Timestamps**: If clock skew causes evidence timestamp to be in the future ($\Delta t < 0$), $\Delta t$ is clamped to $0.0$. This prevents $e^{+\lambda \Delta t}$ from exponentially inflating confidence.
- **Very Old Evidence**: As $\Delta t \to \infty$, $e^{-\lambda \Delta t} \to 0.0$, naturally fading out obsolete evidence.

### Component 3: Corroboration Bonus ($\text{Bonus}(k) = 1 + \beta \ln(1 + k)$)
- **$k$**: The count of **unique, independent evidence sources** that report state $S$.
- **$\beta$ (Beta)**: Scaling coefficient (default: $0.5$).
- **Why Natural Logarithm ($\ln$)?**
  - Linear scaling ($1 + \beta \cdot k$) would allow an attacker to spin up dozens of weak sensors to overwhelm a trusted source.
  - Sub-linear logarithmic scaling follows the **law of diminishing returns**:
    - $k = 1$: $1 + 0.5 \ln(2) \approx 1.3466$ (+34.6%)
    - $k = 2$: $1 + 0.5 \ln(3) \approx 1.5493$ (+54.9%)
    - $k = 3$: $1 + 0.5 \ln(4) \approx 1.6931$ (+69.3%)
    - $k = 10$: $1 + 0.5 \ln(11) \approx 2.1989$
  - Each additional agreeing source adds incremental assurance without unboundedly dominating the formula.

### Component 4: Deduplication Rule
> [!IMPORTANT]
> **Why duplicate source IDs are never counted multiple times:**
> If `PAYMENT` reports `SUCCESS` five times in a row, it is still only **one** independent system! Counting repeated messages from the same service as corroboration would mistake echo chambers for consensus. TAEF extracts unique source IDs per state and retains the **most recent** timestamp.

### Component 5: Normalization
- Sums the raw scores of all candidate states:
  $$\text{TotalRaw} = \text{RawScore}(\text{SUCCESS}) + \text{RawScore}(\text{FAILED}) + \text{RawScore}(\text{UNKNOWN})$$
- Divides each raw score by $\text{TotalRaw}$.
- Guarantees that:
  $$\text{Confidence}(\text{SUCCESS}) + \text{Confidence}(\text{FAILED}) + \text{Confidence}(\text{UNKNOWN}) = 1.0$$
- If no usable evidence exists ($\text{TotalRaw} = 0$), all scores are $0.0$, and the decided state is `UNKNOWN`.

---

## 7. Three Concrete Numerical Examples

### Example 1: Conflicting Evidence with Reliability Difference
- **Context**: Payment gateway says SUCCESS, but Inventory says FAILED.
  - Source A (`PAYMENT`): `SUCCESS`, $R = 0.95$, $\Delta t = 0\text{ s}$
  - Source B (`INVENTORY`): `FAILED`, $R = 0.50$, $\Delta t = 0\text{ s}$
  - Parameters: $\lambda = 0.01$, $\beta = 0.5$
- **Calculations**:
  - $\text{Decay} = e^0 = 1.0$ for both.
  - $\text{SUCCESS}$:
    - Sum weight = $0.95 \times 1.0 = 0.95$
    - $k = 1 \implies \text{Bonus} = 1 + 0.5 \ln(2) \approx 1.34657$
    - $\text{RawScore} = 0.95 \times 1.34657 \approx 1.2792$
  - $\text{FAILED}$:
    - Sum weight = $0.50 \times 1.0 = 0.50$
    - $k = 1 \implies \text{Bonus} = 1 + 0.5 \ln(2) \approx 1.34657$
    - $\text{RawScore} = 0.50 \times 1.34657 \approx 0.6733$
  - $\text{Total} = 1.2792 + 0.6733 = 1.9525$
  - **Normalized Confidences**:
    - $\text{Confidence}(\text{SUCCESS}) = 1.2792 / 1.9525 = \mathbf{0.6552}$ (65.52%)
    - $\text{Confidence}(\text{FAILED}) = 0.6733 / 1.9525 = \mathbf{0.3448}$ (34.48%)
  - **Result**: `SUCCESS` wins with 65.5% confidence.

---

### Example 2: Recency Decay Overcoming Older Evidence
- **Context**: Source A reported SUCCESS 100 seconds ago, but Source B just reported FAILED now.
  - Source A (`SRC-A`): `SUCCESS`, $R = 0.80$, $\Delta t = 100\text{ s}$
  - Source B (`SRC-B`): `FAILED`, $R = 0.80$, $\Delta t = 0\text{ s}$
  - Parameters: $\lambda = 0.01$, $\beta = 0.5$
- **Calculations**:
  - $\text{Decay}(\text{SUCCESS}) = e^{-0.01 \times 100} = e^{-1.0} \approx 0.36788$
  - $\text{Decay}(\text{FAILED}) = e^0 = 1.0$
  - $\text{SUCCESS}$:
    - Sum weight = $0.80 \times 0.36788 = 0.2943$
    - $k = 1 \implies \text{RawScore} = 0.2943 \times 1.34657 = 0.3963$
  - $\text{FAILED}$:
    - Sum weight = $0.80 \times 1.0 = 0.80$
    - $k = 1 \implies \text{RawScore} = 0.80 \times 1.34657 = 1.0773$
  - $\text{Total} = 0.3963 + 1.0773 = 1.4736$
  - **Normalized Confidences**:
    - $\text{Confidence}(\text{SUCCESS}) = 0.3963 / 1.4736 = \mathbf{0.2689}$ (26.89%)
    - $\text{Confidence}(\text{FAILED}) = 1.0773 / 1.4736 = \mathbf{0.7311}$ (73.11%)
  - **Result**: `FAILED` wins because the newer evidence outweighs the decayed older report.

---

### Example 3: Corroboration Overcoming a Single Higher-Reliability Source
- **Context**: Two moderately reliable services agree against one highly reliable service.
  - Source 1 (`ORDER`): `SUCCESS`, $R = 0.60$, $\Delta t = 0\text{ s}$
  - Source 2 (`INVENTORY`): `SUCCESS`, $R = 0.60$, $\Delta t = 0\text{ s}$
  - Source 3 (`PAYMENT`): `FAILED`, $R = 0.95$, $\Delta t = 0\text{ s}$
  - Parameters: $\lambda = 0.01$, $\beta = 0.5$
- **Calculations**:
  - $\text{SUCCESS}$:
    - Sum weight = $0.60 + 0.60 = 1.20$
    - $k = 2 \implies \text{Bonus} = 1 + 0.5 \ln(3) \approx 1.5493$
    - $\text{RawScore} = 1.20 \times 1.5493 = \mathbf{1.8592}$
  - $\text{FAILED}$:
    - Sum weight = $0.95$
    - $k = 1 \implies \text{Bonus} = 1 + 0.5 \ln(2) \approx 1.3466$
    - $\text{RawScore} = 0.95 \times 1.3466 = \mathbf{1.2792}$
  - $\text{Total} = 1.8592 + 1.2792 = 3.1384$
  - **Normalized Confidences**:
    - $\text{Confidence}(\text{SUCCESS}) = 1.8592 / 3.1384 = \mathbf{0.5924}$ (59.24%)
    - $\text{Confidence}(\text{FAILED}) = 1.2792 / 3.1384 = \mathbf{0.4076}$ (40.76%)
  - **Result**: `SUCCESS` wins because corroboration between two independent sources boosted the collective score past the single dissenting report.

---

## 8. Complexity & Performance Analysis

- **Time Complexity: $O(n)$**
  - Grouping $n$ evidence items by state and deduplicating by `sourceId` takes $O(n)$ time using hash maps.
  - Calculating decay, corroboration, and summation across the 3 fixed states takes $O(k)$ where $k \le n$, which is $O(n)$.
  - Normalization iterates over the 3 states ($O(1)$).
  - Overall time complexity is strictly linear: **$O(n)$**.
  - Confirmed by benchmark test: **5,000 evidence items fused in under 15 milliseconds.**
- **Memory Complexity: $O(u)$**
  - Space complexity is bounded by $u \le n$, where $u$ is the number of unique sources. For typical distributed architectures with 3 to 10 services, memory usage is virtually negligible ($< 1\text{ KB}$).

---

## 9. Verification & Test Suite Structure

A total of **69 tests** are active and passing:

```
TAEF Test Suite Summary:
├── taef-core (41 tests)
│   ├── StateTransitionValidatorTest (22 tests) - Phase 0 state machine rules
│   └── TrustAdaptiveFusionEngineTest (19 tests) - Phase 3 mathematical fusion
│       ├── Single SUCCESS / Single FAILED
│       ├── Multiple agreeing sources (SUCCESS & FAILED)
│       ├── Conflicting evidence partitioning
│       ├── Reliability weighting
│       ├── Exponential recency decay
│       ├── Logarithmic corroboration bonus
│       ├── Same-source duplicate deduplication
│       ├── UNKNOWN handling
│       ├── Empty evidence handling
│       ├── Future timestamp clamping
│       ├── Very old timestamp decay
│       ├── Boundary reliability clamping
│       ├── Normalization summing to 1.0
│       ├── NaN & Infinity avoidance
│       ├── Exact mathematical benchmark test
│       ├── Determinism verification
│       └── O(n) performance benchmark (5,000 items)
└── taef-server (28 tests)
    ├── TransactionCoordinatorImplIT (5 tests) - Phase 1 coordinator
    ├── TransactionControllerIT (5 tests) - Phase 1 REST
    ├── EvidenceSourceRegistryTest (4 tests) - Phase 2 registry
    ├── SimulatorEvidenceSourceTest (5 tests) - Phase 2 HTTP sources
    ├── EvidenceCollectorImplIT (3 tests) - Phase 2 collector persistence
    ├── EvidenceCollectionEndpointIT (2 tests) - Phase 2 REST trigger
    └── EvidenceFusionEndpointIT (4 tests) - Phase 3 REST fusion endpoint
        ├── Real evidence fusion via Testcontainers PostgreSQL 16
        ├── Empty evidence handling (returns 0.0 confidence, decided UNKNOWN)
        ├── 404 on nonexistent transaction
        └── Conflicting evidence resolution via REST
```

---

## 10. What Phase 3 Deliberately Does NOT Do

To preserve clean architectural modularity:
1. **NO Recovery Action Decision**: The engine does not decide `VERIFY`, `WAIT`, `COMPENSATE`, or `ESCALATE`. It only answers: *"What is the probability of each state given empirical evidence?"*
2. **NO Threshold Cutoffs**: Does not define whether 70% or 95% is required for commit.
3. **NO State Transitions**: Does not change `TransactionState` (e.g. does not move `IN_DOUBT` to `COMPLETED`).
4. **NO Resource Unlocking**: Does not interact with `resource_reservations`.
5. **NO Online Reliability Learning**: Does not mutate historical source reliability scores in this phase.

All decision-making based on this fused output is strictly reserved for **Phase 4 (Recovery Decision Engine)**.

---

## 11. Viva Questions & Model Answers

### Q1: What is the primary purpose of Phase 3 in TAEF?
> **Answer**: Phase 3 implements the mathematical core of TAEF. It takes raw empirical observations from external sources gathered in Phase 2 and applies trust weighting, recency decay, and logarithmic corroboration to produce a calibrated, normalized confidence score for each candidate transaction state.

### Q2: Why is recency decay formulated as an exponential decay function?
> **Answer**: In distributed systems, evidence rapidly stales. An exponential decay function ($e^{-\lambda \Delta t}$) provides a smooth, continuous penalty for elapsed time without abrupt cutoffs. It has a well-defined half-life ($\ln(2)/\lambda$) and ensures that ancient evidence naturally asymptotically approaches zero without ever producing negative numbers or discontinuities.

### Q3: Why is corroboration bonus logarithmic rather than linear?
> **Answer**: Logarithmic scaling ($1 + \beta \ln(1 + k)$) enforces the economic principle of diminishing returns. Going from 1 source to 2 sources provides significant additional certainty (+54.9%), while going from 9 sources to 10 adds only marginal new confidence. Linear scaling would allow a cluster of low-quality sensors to artificially inflate a bad state's score.

### Q4: How does TAEF ensure that one source calling in 10 times doesn't overpower other sources?
> **Answer**: Through strict deduplication by `sourceId`. The engine groups evidence by state and maps by unique source ID, retaining only the latest timestamp from each independent service. Therefore, $k$ represents the count of *unique systems*, not the count of messages.

### Q5: How is framework independence maintained between taef-core and taef-server?
> **Answer**: The mathematical engine (`TrustAdaptiveFusionEngine`), configuration (`FusionConfig`), and models (`FusionResult`, `Evidence`) live entirely in `taef-core` with zero Spring dependencies. `taef-server` acts as an adapter: it fetches data using Spring Data JPA, maps database entities to core models, and feeds them into the pure core engine.

---

## 12. Read the Code in This Order

To review the Phase 3 implementation in logical architectural order:
1. [`FusionConfig.java`](file:///c:/Users/kanee/Desktop/taef/taef-core/src/main/java/com/taef/core/engine/FusionConfig.java) &mdash; Understand the parameters ($\lambda$, $\beta$).
2. [`FusionEngine.java`](file:///c:/Users/kanee/Desktop/taef/taef-core/src/main/java/com/taef/core/engine/FusionEngine.java) &mdash; Inspect the core interface contract.
3. [`TrustAdaptiveFusionEngine.java`](file:///c:/Users/kanee/Desktop/taef/taef-core/src/main/java/com/taef/core/engine/TrustAdaptiveFusionEngine.java) &mdash; Follow the mathematical fusion implementation.
4. [`TrustAdaptiveFusionEngineTest.java`](file:///c:/Users/kanee/Desktop/taef/taef-core/src/test/java/com/taef/core/engine/TrustAdaptiveFusionEngineTest.java) &mdash; Review the 19 mathematical tests and benchmarks.
5. [`FusionEngineConfig.java`](file:///c:/Users/kanee/Desktop/taef/taef-server/src/main/java/com/taef/server/config/FusionEngineConfig.java) &mdash; See how Spring instantiates the engine.
6. [`EvidenceFusionService.java`](file:///c:/Users/kanee/Desktop/taef/taef-server/src/main/java/com/taef/server/engine/EvidenceFusionService.java) &mdash; See database loading and core model translation.
7. [`TransactionController.java`](file:///c:/Users/kanee/Desktop/taef/taef-server/src/main/java/com/taef/server/controller/TransactionController.java) &mdash; Inspect `GET /transactions/{id}/evidence/fusion`.
8. [`EvidenceFusionEndpointIT.java`](file:///c:/Users/kanee/Desktop/taef/taef-server/src/test/java/com/taef/server/controller/EvidenceFusionEndpointIT.java) &mdash; Review the end-to-end integration tests.
