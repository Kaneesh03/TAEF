# TAEF Database Migration Guide

This document describes the canonical migration discipline and verification protocols for the TAEF PostgreSQL database.

---

## 1. Migration Source-of-Truth Rule

Automated Flyway migrations during application startup are permanently **disabled** (`spring.flyway.enabled: false`) to safeguard managed Supabase cloud databases against unexpected schema changes during service launches.

The developer/operator applies all migrations manually.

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

## 2. Table Inventory (12 Core Tables)

The TAEF transactional and domain architecture comprises exactly 12 public tables:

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

*(Note: Migration V6 adds the `reliability_learned` column to `transactions`; the total table count remains 12).*

---

## 3. Post-Migration Verification Queries

After applying migrations in the Supabase SQL editor, verify schema health and row-level security using the following SQL queries:

### Verify Table Count (Expect: 12)
```sql
SELECT count(*) 
FROM information_schema.tables 
WHERE table_schema = 'public';
-- Expected result: 12 (both before and after V6, as V6 adds a column only)
```

### Verify Row-Level Security Status (Expect: all `relrowsecurity = true`)
```sql
SELECT relname, relrowsecurity 
FROM pg_class 
WHERE relname IN (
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
)
ORDER BY relname;
-- Expected result: all 12 rows must have relrowsecurity = true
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
- By enabling RLS across all 12 tables without defining permissive public policies, direct queries via Supabase REST/GraphQL (`anon` or `authenticated` roles) are completely denied.
- This ensures all data access must pass through TAEF's authenticated middleware with Bearer token validation and strict tenant isolation.
