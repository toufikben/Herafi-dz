-- 029 verification. Run after 029_purchases.sql.
-- Every assertion raises an exception on failure. Read-only: it inspects
-- catalogs, it does not insert fixtures.

do $$
begin
    -- Table exists with RLS on.
    if not exists (select 1 from pg_tables where schemaname='public' and tablename='purchases' and rowsecurity) then
        raise exception 'FAIL 029-01: purchases missing or RLS disabled';
    end if;
    if not exists (select 1 from pg_tables where schemaname='public' and tablename='subscriptions' and rowsecurity) then
        raise exception 'FAIL 029-02: subscriptions missing or RLS disabled';
    end if;

    -- Purchase token idempotency key.
    if not exists (select 1 from pg_indexes where indexname='purchases_purchase_token_key') then
        raise exception 'FAIL 029-03: unique index on purchases.purchase_token missing';
    end if;

    -- Exactly one subscription row per craftsman.
    if not exists (
        select 1 from pg_indexes
        where indexname like 'subscriptions_craftsman_id_key'
    ) then
        raise exception 'FAIL 029-04: unique constraint on subscriptions.craftsman_id missing';
    end if;

    -- No write policy may exist for clients on either table.
    if exists (
        select 1 from pg_policies
        where schemaname='public'
          and tablename in ('purchases', 'subscriptions')
          and cmd in ('INSERT', 'UPDATE', 'DELETE', 'ALL')
    ) then
        raise exception 'FAIL 029-05: a write policy exists — clients could forge entitlements';
    end if;

    -- Owner read policy present on both tables.
    if not exists (
        select 1 from pg_policies
        where schemaname='public' and tablename='purchases' and cmd='SELECT'
    ) then
        raise exception 'FAIL 029-06: purchases owner read policy missing';
    end if;
    if not exists (
        select 1 from pg_policies
        where schemaname='public' and tablename='subscriptions' and cmd='SELECT'
    ) then
        raise exception 'FAIL 029-07: subscriptions owner read policy missing';
    end if;

    -- Entitlement function is definer-side only: not callable by app roles.
    if has_function_privilege('authenticated', 'public.craftsman_has_pro(uuid)', 'execute') then
        raise exception 'FAIL 029-08: authenticated can execute craftsman_has_pro';
    end if;
    if has_function_privilege('anon', 'public.craftsman_has_pro(uuid)', 'execute') then
        raise exception 'FAIL 029-09: anon can execute craftsman_has_pro';
    end if;
    if not has_function_privilege('service_role', 'public.craftsman_has_pro(uuid)', 'execute') then
        raise exception 'FAIL 029-10: service_role cannot execute craftsman_has_pro';
    end if;

    -- Sweeper present and service-role only.
    if not exists (select 1 from pg_proc where proname='close_expired_subscriptions') then
        raise exception 'FAIL 029-11: close_expired_subscriptions missing';
    end if;
    if has_function_privilege('authenticated', 'public.close_expired_subscriptions()', 'execute') then
        raise exception 'FAIL 029-12: authenticated can run the sweeper';
    end if;

    -- Cron job registered.
    if not exists (select 1 from cron.job where jobname = 'herafi-close-subscriptions') then
        raise exception 'FAIL 029-13: cron job herafi-close-subscriptions not scheduled';
    end if;

    -- Status vocabularies are constrained (no free-text statuses from a bad deploy).
    if not exists (
        select 1 from information_schema.check_constraints
        where constraint_name like 'purchases_status_check%'
    ) then
        raise exception 'FAIL 029-14: purchases.status check missing';
    end if;
    if not exists (
        select 1 from information_schema.check_constraints
        where constraint_name like 'subscriptions_status_check%'
    ) then
        raise exception 'FAIL 029-15: subscriptions.status check missing';
    end if;

    -- Boost purchases can be revoked through the placement they paid for.
    if not exists (
        select 1 from information_schema.columns
        where table_schema='public' and table_name='sponsored_listings' and column_name='purchase_id'
    ) then
        raise exception 'FAIL 029-16: sponsored_listings.purchase_id missing';
    end if;

    raise notice 'PASS 029 SQL: all structural assertions OK';
end $$;
