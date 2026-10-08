---
phase: 8
plan: 1
wave: 1
depends_on: []
files_modified:
  - taef-core/src/main/java/com/taef/core/engine/RecoveryRetryPolicy.java
  - taef-core/src/main/java/com/taef/core/engine/ExponentialBackoffRetryPolicy.java
  - taef-core/src/test/java/com/taef/core/engine/ExponentialBackoffRetryPolicyTest.java
autonomous: true
user_setup: []
must_haves:
  truths:
    - "RecoveryRetryPolicy interface provides canRetry, computeBackoff, and configuration accessors"
    - "ExponentialBackoffRetryPolicy computes deterministic backoff without jitter, capped at maxBackoff"
    - "canRetry returns false once currentAttempts reaches or exceeds maxAttempts"
    - "taef-core remains framework-independent with zero Spring/external dependencies"
  artifacts:
    - "taef-core/src/main/java/com/taef/core/engine/RecoveryRetryPolicy.java"
    - "taef-core/src/main/java/com/taef/core/engine/ExponentialBackoffRetryPolicy.java"
    - "taef-core/src/test/java/com/taef/core/engine/ExponentialBackoffRetryPolicyTest.java"
---

# Plan 8.1: Core Recovery Retry Policy Interface & Implementation

<objective>
Define pure Java contracts for retry policies in `taef-core`, implement a deterministic exponential backoff policy, and validate boundary behaviors (exhaustion thresholds, multiplier calculations, clamping to max backoff) with thorough unit tests.

Purpose: Provide the mathematical and policy foundation for retrying stuck in-doubt transaction recovery in a domain-agnostic, framework-free manner.
Output: `RecoveryRetryPolicy.java`, `ExponentialBackoffRetryPolicy.java`, and unit test suite.
</objective>

<context>
Load for context:
- .gsd/SPEC.md
- .gsd/DECISIONS.md
- taef-core/src/main/java/com/taef/core/engine/StateTransitionValidator.java
</context>

<tasks>

<task type="auto">
  <name>Create RecoveryRetryPolicy interface and ExponentialBackoffRetryPolicy in taef-core</name>
  <files>
    taef-core/src/main/java/com/taef/core/engine/RecoveryRetryPolicy.java
    taef-core/src/main/java/com/taef/core/engine/ExponentialBackoffRetryPolicy.java
  </files>
  <action>
    1. In `RecoveryRetryPolicy.java`:
       - Define interface methods:
         - `boolean canRetry(int currentAttempts)`: true if `currentAttempts < getMaxAttempts()`.
         - `Duration computeBackoff(int currentAttempts)`: calculates delay for the next attempt.
         - `int getMaxAttempts()`
         - `Duration getInitialBackoff()`
         - `Duration getMaxBackoff()`
         - `double getBackoffMultiplier()`
    2. In `ExponentialBackoffRetryPolicy.java`:
       - Implement `RecoveryRetryPolicy`.
       - Constructor validates: `maxAttempts > 0`, `initialBackoff` positive, `multiplier >= 1.0`, `maxBackoff >= initialBackoff`.
       - Implement default parameter constructor: `maxAttempts=3`, `initialBackoff=2s`, `multiplier=2.0`, `maxBackoff=30s`.
       - `computeBackoff(int currentAttempts)`:
         - If `currentAttempts <= 0`, return `initialBackoff`.
         - Compute `delay = initialBackoff * Math.pow(multiplier, currentAttempts)`.
         - Clamp to `maxBackoff`.
         - No jitter (deterministic calculation for explainability and testability).
       - Ensure pure Java standard library only (no Spring, no external dependencies).
  </action>
  <verify>.\gradlew.bat :taef-core:compileJava</verify>
  <done>Pure Java retry policy interface and exponential backoff implementation compile cleanly.</done>
</task>

<task type="auto">
  <name>Create comprehensive unit tests for ExponentialBackoffRetryPolicy</name>
  <files>
    taef-core/src/test/java/com/taef/core/engine/ExponentialBackoffRetryPolicyTest.java
  </files>
  <action>
    In `ExponentialBackoffRetryPolicyTest.java`, create JUnit 5 unit tests verifying:
    1. Default constructor values (maxAttempts=3, initialBackoff=2s, multiplier=2.0, maxBackoff=30s).
    2. Invalid constructor arguments throw `IllegalArgumentException` (negative attempts, zero backoff, invalid multiplier).
    3. `canRetry` boundary behavior:
       - Attempt 0 -> true
       - Attempt 1 -> true
       - Attempt 2 -> true
       - Attempt 3 -> false (exhausted)
       - Attempt 4 -> false
    4. Deterministic backoff calculations:
       - Attempt 0: 2s
       - Attempt 1: 4s
       - Attempt 2: 8s
       - Attempt 3: 16s
       - Clamping: large attempt (e.g. attempt 10) capped at maxBackoff (30s).
    5. Negative attempt handling gracefully returns initialBackoff.
  </action>
  <verify>.\gradlew.bat :taef-core:test --tests "com.taef.core.engine.ExponentialBackoffRetryPolicyTest"</verify>
  <done>All unit tests pass with 100% branch and boundary coverage.</done>
</task>

</tasks>

<verification>
After all tasks, verify:
- [ ] `RecoveryRetryPolicy` interface and `ExponentialBackoffRetryPolicy` class exist in `com.taef.core.engine`
- [ ] No framework or Spring imports in `taef-core`
- [ ] `.\gradlew.bat :taef-core:test` passes with zero failures
</verification>

<success_criteria>
- [ ] All tasks completed
- [ ] Clean deterministic backoff calculations tested
- [ ] Unit tests pass
</success_criteria>
