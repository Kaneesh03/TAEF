# TAEF Database Migration Guide

This document describes the canonical migration discipline and verification protocols for the TAEF PostgreSQL database.

---

## 1. Migration Source-of-Truth Rule

Automated Flyway migrations during application startup are permanently **disabled** (`spring.flyway.enabled: false`) to safeguard managed Supabase cloud databases against unexpected schema changes during service launches.

The developer/operator applies all migrations manually.

### Phase 17 rollout

After V7, apply [V8](../taef-server/src/main/resources/db/migration/V8__recovery_delivery.sql) or the [Supabase equivalent](../supabase/migrations/20261214000002_recovery_delivery.sql) once. Verify that recovery_jobs and recovery_actions exist with row level security enabled and the server database role has access. The two tables contain tenant delivery records, including endpoint configuration. Keep them private to the backend. Review any pre-existing VERIFIED_SUCCESS and VERIFIED_FAILURE transactions separately. V8 never invents acknowledgement records or replays historical payments. The schema now has 14 application tables.

### Phase 16 rollout

Before starting the updated server on an existing schema, apply [V7](../taef-server/src/main/resources/db/migration/V7__checkout_authorities.sql) or its [Supabase equivalent](../supabase/migrations/20261214000001_checkout_authorities.sql) once using the database's migration process. The local disposable baseline uses Flyway and requires no managed database.

V7 adds nullable payment_source, inventory_source, order_source and evidence_batch columns to transactions, and evidence_batch to evidence. It leaves existing rows unchanged. Review unresolved tenant transactions created before V7 individually. They lack trusted bindings and cannot be automatically verified. Do not reconstruct payment confirmation from a historical vote. See [Phase 16](review/PHASE_16.md).

```sql
SELECT table_name, column_name, data_type
FROM information_schema.columns
WHERE table_schema = 'public'
  AND ((table_name = 'transactions' AND column_name IN
       ('payment_source','inventory_source','order_source','evidence_batch'))
    OR (table_name = 'evidence' AND column_name = 'evidence_batch'));
```

Expect five rows. Both evidence_batch columns should be UUIDs.

### The Canonical Authoring Process:
1. **Flyway Migration First**: Always author the migration in `taef-server/src/main/resources/db/migration/` following the Flyway naming convention:
   `V<N>__<description>.sql` (e.g., `V5__enable_row_level_security.sql`).
2. **Mirror to Supabase**: Copy the exact idempotent SQL content to `supabase/migrations/` using a 14-digit timestamp prefix:
   `YYYYMMDDHHMMSS_<description>.sql` (e.g., `20261104000001_enable_rls.sql`).
3. **Strict Idempotency**:
   - DDL statements must utilize `IF NOT EXISTS` (e.g. `ALTER TABLE ... ADD COLUMN IF NOT EXISTS`).
   - Complex schema operations must execute inside `DO $$ BEGIN ... END $$;` blocks with existence checks.
   - Insert operations must include `ON CONFLICT (...) DO NOTHING`.
4. **Never run destructive commands**:
   - Never run `npx supabase db push`, `flyway:clean`, or automated schema dropping commands against live or staging databases.

---

## 2. Table inventory after V8

TAEF uses 14 application tables in the public schema.

1. `transactions`
2. `transaction_events`
3. `evidence_sources`
4. `evidence`
5. `resources`
6. `resource_reservations`
7. `products`
8. `orders`
9. `order_items`
10. `apps`
11. `api_keys`
12. `participant_configs`
13. `recovery_jobs`
14. `recovery_actions`

---

## 3. Post-Migration Verification Queries

After applying migrations in the Supabase SQL editor, verify schema health and row-level security using the following SQL queries:

### Verify application table count
```sql
SELECT count(*)
FROM information_schema.tables
WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
AND table_name IN ('transactions', 'transaction_events', 'evidence_sources', 'evidence',
    'resources', 'resource_reservations', 'products', 'orders', 'order_items', 'apps',
    'api_keys', 'participant_configs', 'recovery_jobs', 'recovery_actions');
-- Expect 14 after V8
```

### Verify Row-Level Security Status (Expect: all `relrowsecurity = true`)
```sql
SELECT relname, relrowsecurity 
FROM pg_class 
WHERE relnamespace = 'public'::regnamespace AND relname IN (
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
    'participant_configs',
    'recovery_jobs',
    'recovery_actions'
)
ORDER BY relname;
-- All 14 rows should have relrowsecurity = true
```

### Verify V6 Column Presence
```sql
SELECT column_name, data_type, column_default, is_nullable
FROM information_schema.columns
WHERE table_schema = 'public' 
  AND table_name = 'transactions' 
  AND column_name = 'reliability_learned';
-- Expected result: 1 row with data_type = 'boolean', column_default = 'false', is_nullable = 'NO'
```

---

## 4. Row-Level Security (RLS) Rationale

- The TAEF Spring Boot backend connects using the PostgreSQL superuser/owner role (`postgres`), which automatically bypasses RLS policies in PostgreSQL.
- Verify row-level security and role grants across all 14 tables before exposing the database to client applications.
- This ensures all data access must pass through TAEF's authenticated middleware with Bearer token validation and strict tenant isolation.

