---
phase: 8
plan: 3
wave: 2
depends_on:
  - "8-01"
  - "8-02"
files_modified:
  - taef-server/src/main/java/com/taef/server/persistence/TransactionRepository.java
  - taef-server/src/main/java/com/taef/server/config/RecoveryRetryConfig.java
  - taef-server/src/main/java/com/taef/server/engine/StuckTransactionDetector.java
autonomous: true
user_setup: []
must_haves:
  truths:
    - "TransactionRepository provides atomic queries for detecting stuck transactions, exhausted transactions, and claiming candidates"
    - "claimForRecovery query atomically increments retry_count and sets next_retry_at, preventing concurrent workers from claiming the same transaction twice"
    - "RecoveryRetryConfig exposes a RecoveryRetryPolicy bean initialized from application.yml"
    - "StuckTransactionDetector detects eligible stuck transactions and escalates exhausted transactions to MANUAL_ESCALATION with reason 'Retry budget exhausted'"
  artifacts:
    - "taef-server/src/main/java/com/taef/server/persistence/TransactionRepository.java"
    - "taef-server/src/main/java/com/taef/server/config/RecoveryRetryConfig.java"
    - "taef-server/src/main/java/com/taef/server/engine/StuckTransactionDetector.java"
---

# Plan 8.3: Stuck Transaction Detection & Safe Retry Claiming Service

<objective>
Implement repository queries and a dedicated Spring service for stuck transaction detection, safe concurrency-guaranteed retry claiming, and automatic escalation of exhausted transactions to `MANUAL_ESCALATION`.

Purpose: Provide the core recovery primitives that query eligible in-doubt transactions, prevent duplicate processing by concurrent threads, and enforce retry budget limits.
Output: Query methods in `TransactionRepository`, `RecoveryRetryConfig`, and `StuckTransactionDetector` service.
</objective>

<context>
Load for context:
- .gsd/SPEC.md
- .gsd/DECISIONS.md
- taef-core/src/main/java/com/taef/core/engine/RecoveryRetryPolicy.java
- taef-core/src/main/java/com/taef/core/engine/StateTransitionValidator.java
- taef-server/src/main/java/com/taef/server/persistence/TransactionRepository.java
- taef-server/src/main/java/com/taef/server/engine/TransactionCoordinatorImpl.java
</context>

<tasks>

<task type="auto">
  <name>Add atomic detection and safe claiming queries to TransactionRepository, and wire RecoveryRetryConfig</name>
  <files>
    taef-server/src/main/java/com/taef/server/persistence/TransactionRepository.java
    taef-server/src/main/java/com/taef/server/config/RecoveryRetryConfig.java
  </files>
  <action>
    1. In `TransactionRepository.java`:
       - Extend `JpaRepository<TransactionEntity, UUID>`.
       - Add query `findStuckTransactionIds(@Param("threshold") Instant threshold, @Param("now") Instant now, @Param("maxAttempts") int maxAttempts)`:
         ```sql
         SELECT transaction_id FROM transactions
         WHERE current_state = 'IN_DOUBT'
           AND updated_at < :threshold
           AND (next_retry_at IS NULL OR next_retry_at <= :now)
           AND retry_count < :maxAttempts
         ORDER BY updated_at ASC
         ```
       - Add query `findExhaustedTransactionIds(@Param("maxAttempts") int maxAttempts)`:
         ```sql
         SELECT transaction_id FROM transactions
         WHERE current_state = 'IN_DOUBT'
           AND retry_count >= :maxAttempts
         ORDER BY updated_at ASC
         ```
       - Add modifying query `claimForRecovery(@Param("transactionId") UUID transactionId, @Param("scheduledNextRetry") Instant scheduledNextRetry, @Param("now") Instant now, @Param("maxAttempts") int maxAttempts)`:
         ```sql
         UPDATE transactions
         SET retry_count = retry_count + 1,
             next_retry_at = :scheduledNextRetry,
             updated_at = :now
         WHERE transaction_id = :transactionId
           AND current_state = 'IN_DOUBT'
           AND (next_retry_at IS NULL OR next_retry_at <= :now)
           AND retry_count < :maxAttempts
         ```
         Returns integer count of updated rows (1 = success/claimed, 0 = raced or ineligible).
    2. In `RecoveryRetryConfig.java`:
       - Create Spring `@Configuration`.
       - Inject properties: `@Value("${taef.recovery.max-attempts:3}") int maxAttempts`, `@Value("${taef.recovery.initial-backoff:2s}") Duration initialBackoff`, `@Value("${taef.recovery.backoff-multiplier:2.0}") double multiplier`, `@Value("${taef.recovery.max-backoff:30s}") Duration maxBackoff`.
       - Expose `@Bean public RecoveryRetryPolicy recoveryRetryPolicy()`.
  </action>
  <verify>.\gradlew.bat :taef-server:compileJava</verify>
  <done>TransactionRepository queries and RecoveryRetryConfig compile successfully.</done>
</task>

<task type="auto">
  <name>Implement StuckTransactionDetector service</name>
  <files>
    taef-server/src/main/java/com/taef/server/engine/StuckTransactionDetector.java
  </files>
  <action>
    In `StuckTransactionDetector.java`:
    - Annotate as `@Service`.
    - Constructor inject: `TransactionRepository`, `TransactionCoordinator`, `RecoveryRetryPolicy`, and `@Value("${taef.recovery.stuck-threshold:30s}") Duration stuckThreshold`.
    - Implement methods:
      1. `List<UUID> detectStuckTransactions()`:
         - Computes `threshold = Instant.now().minus(stuckThreshold)` and `now = Instant.now()`.
         - Calls `transactionRepository.findStuckTransactionIds(threshold, now, retryPolicy.getMaxAttempts())`.
      2. `boolean claimAndScheduleRetry(UUID transactionId)`:
         - Looks up transaction entity to inspect `retryCount`. If absent, return false.
         - Computes backoff delay via `retryPolicy.computeBackoff(entity.getRetryCount())`.
         - Computes `scheduledNextRetry = Instant.now().plus(delay)`.
         - Calls `int updated = transactionRepository.claimForRecovery(transactionId, scheduledNextRetry, Instant.now(), retryPolicy.getMaxAttempts())`.
         - Returns `updated > 0`.
      3. `int escalateExhaustedTransactions()`:
         - Calls `transactionRepository.findExhaustedTransactionIds(retryPolicy.getMaxAttempts())`.
         - For each ID, calls `transactionCoordinator.transitionTo(id.toString(), TransactionState.MANUAL_ESCALATION, "Retry budget exhausted")`.
         - Returns number of escalated transactions.
  </action>
  <verify>.\gradlew.bat :taef-server:compileJava</verify>
  <done>StuckTransactionDetector service implemented with clean error handling and atomic claiming.</done>
</task>

</tasks>

<verification>
After all tasks, verify:
- [ ] `TransactionRepository` contains native queries for stuck detection and atomic claiming
- [ ] `RecoveryRetryConfig` creates the `RecoveryRetryPolicy` bean
- [ ] `StuckTransactionDetector` handles detection, atomic claiming, and escalation to `MANUAL_ESCALATION`
- [ ] `.\gradlew.bat :taef-server:compileJava` passes cleanly
</verification>

<success_criteria>
- [ ] All tasks completed
- [ ] Concurrency safety verified at SQL query level
- [ ] Compilation succeeds
</success_criteria>
