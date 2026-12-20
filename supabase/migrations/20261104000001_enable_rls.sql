-- V5: Enable Row-Level Security (RLS) on all TAEF tables
--
-- Security rationale:
-- The TAEF backend service connects using the 'postgres' database role which bypasses
-- Row-Level Security (RLS) by default as table owner/superuser.
-- With RLS enabled and no permissive policies defined, direct access from Supabase client
-- interfaces (such as 'anon' or 'authenticated' roles) is completely denied, safeguarding
-- multi-tenant transactions, API keys, evidence, and resource reservations.

DO $$
DECLARE
    tbl text;
    target_tables text[] := ARRAY[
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
    FOREACH tbl IN ARRAY target_tables
    LOOP
        IF EXISTS (
            SELECT 1
            FROM information_schema.tables
            WHERE table_schema = 'public'
              AND table_name = tbl
        ) THEN
            EXECUTE format('ALTER TABLE public.%I ENABLE ROW LEVEL SECURITY;', tbl);
        END IF;
    END LOOP;
END $$;

