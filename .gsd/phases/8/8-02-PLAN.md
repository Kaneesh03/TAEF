---
phase: 8
plan: 2
wave: 1
depends_on: []
files_modified:
  - taef-server/src/main/resources/db/migration/V2__add_retry_metadata.sql
  - taef-server/src/main/java/com/taef/server/persistence/TransactionEntity.java
  - taef-server/src/main/resources/application.yml
autonomous: true
user_setup: []
must_haves:
  truths:
    - "V2 migration adds retry_count INT NOT NULL DEFAULT 0 and next_retry_at TIMESTAMP to transactions"
    - "TransactionEntity correctly maps retryCount and nextRetryAt with getters and setters"
    - "Existing constructors or constructors with default retry values preserve backward compatibility"
    - "application.yml configures taef.recovery properties (stuck-threshold, max-attempts, backoff settings)"
  artifacts:
    - "taef-server/src/main/resources/db/migration/V2__add_retry_metadata.sql"
    - "taef-server/src/main/java/com/taef/server/persistence/TransactionEntity.java"
    - "taef-server/src/main/resources/application.yml"
---

# Plan 8.2: Database Migration, Entity Mapping & Configuration

<objective>
Introduce Flyway migration `V2__add_retry_metadata.sql` to add retry tracking columns to the `transactions` table, update `TransactionEntity` with JPA mappings, and define Spring configuration properties for stuck transaction detection and retry policies.

Purpose: Provide the durable persistence layer and operational configuration needed to detect stuck transactions and track retry attempts.
Output: Flyway V2 migration script, updated `TransactionEntity`, and updated `application.yml`.
</objective>

<context>
Load for context:
- .gsd/SPEC.md
- .gsd/DECISIONS.md
- taef-server/src/main/resources/db/migration/V1__init.sql
- taef-server/src/main/java/com/taef/server/persistence/TransactionEntity.java
- taef-server/src/main/resources/application.yml
</context>

<tasks>

<task type="auto">
  <name>Create Flyway V2 migration and update TransactionEntity</name>
  <files>
    taef-server/src/main/resources/db/migration/V2__add_retry_metadata.sql
    taef-server/src/main/java/com/taef/server/persistence/TransactionEntity.java
  </files>
  <action>
    1. Create `taef-server/src/main/resources/db/migration/V2__add_retry_metadata.sql`:
       ```sql
       ALTER TABLE transactions
         ADD COLUMN retry_count INT NOT NULL DEFAULT 0,
         ADD COLUMN next_retry_at TIMESTAMP;

       CREATE INDEX idx_transactions_stuck_recovery
         ON transactions (current_state, updated_at, next_retry_at, retry_count);
       ```
    2. In `TransactionEntity.java`:
       - Add `@Column(name = "retry_count", nullable = false) private int retryCount = 0;`
       - Add `@Column(name = "next_retry_at") private Instant nextRetryAt;`
       - Add getters and setters for `retryCount` and `nextRetryAt`.
       - Retain the existing 5-argument constructor (`transactionId, orderId, currentState, createdAt, updatedAt`) initializing `retryCount = 0` and `nextRetryAt = null` for backward compatibility.
       - Provide an overloaded full-arguments constructor if desired.
  </action>
  <verify>.\gradlew.bat :taef-server:compileJava</verify>
  <done>Flyway migration file created and TransactionEntity maps retry fields cleanly.</done>
</task>

<task type="auto">
  <name>Add recovery retry configuration properties to application.yml</name>
  <files>
    taef-server/src/main/resources/application.yml
  </files>
  <action>
    In `taef-server/src/main/resources/application.yml`:
    Under `taef:`, add the `recovery` configuration section:
    ```yaml
      recovery:
        stuck-threshold: 30s
        max-attempts: 3
        initial-backoff: 2s
        backoff-multiplier: 2.0
        max-backoff: 30s
    ```
    Ensure proper YAML indentation and preserve existing `taef.evidence` and `taef.resource` settings.
  </action>
  <verify>.\gradlew.bat :taef-server:processResources</verify>
  <done>application.yml defines all default retry parameters matching DECISIONS.md.</done>
</task>

</tasks>

<verification>
After all tasks, verify:
- [ ] `V2__add_retry_metadata.sql` is present under `db/migration/`
- [ ] `TransactionEntity` compiles and provides getters/setters for `retryCount` and `nextRetryAt`
- [ ] `application.yml` contains `taef.recovery` properties
- [ ] `.\gradlew.bat :taef-server:compileJava` passes
</verification>

<success_criteria>
- [ ] Migration and entity mapping complete
- [ ] Full backward compatibility of existing TransactionEntity constructors preserved
</success_criteria>
