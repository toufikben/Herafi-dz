-- 030 verification. Run after 030_ad_requests.sql.
-- Every assertion raises an exception on failure. Read-only: it inspects
-- catalogs and calls the approve RPC expecting refusal, it inserts nothing.

do $$
begin
    -- Table exists with RLS on.
    if not exists (select 1 from pg_tables where schemaname='public' and tablename='ad_requests' and rowsecurity) then
        raise exception 'FAIL 030-01: ad_requests missing or RLS disabled';
    end if;

    -- One pending request per craftsman per tier.
    if not exists (select 1 from pg_indexes where indexname='ad_requests_one_pending_per_tier_idx') then
        raise exception 'FAIL 030-02: one-pending-per-tier unique index missing';
    end if;

    -- Insert policy exists (own row only is enforced in the policy body).
    if not exists (
        select 1 from pg_policies
        where schemaname='public' and tablename='ad_requests' and cmd='INSERT'
    ) then
        raise exception 'FAIL 030-03: insert policy missing';
    end if;

    -- No client write path beyond insert: decisions are RPC-only.
    if exists (
        select 1 from pg_policies
        where schemaname='public' and tablename='ad_requests'
          and cmd in ('UPDATE', 'DELETE', 'ALL')
    ) then
        raise exception 'FAIL 030-04: a client update/delete policy exists';
    end if;

    -- Table grants: authenticated may insert+select, never update/delete.
    if not has_table_privilege('authenticated', 'public.ad_requests', 'INSERT') then
        raise exception 'FAIL 030-05: authenticated lacks INSERT on ad_requests';
    end if;
    if has_table_privilege('authenticated', 'public.ad_requests', 'UPDATE') then
        raise exception 'FAIL 030-06: authenticated can UPDATE ad_requests directly';
    end if;
    if has_table_privilege('authenticated', 'public.ad_requests', 'DELETE') then
        raise exception 'FAIL 030-07: authenticated can DELETE ad_requests directly';
    end if;

    -- Decision RPCs exist; anon cannot execute them at all.
    if not exists (select 1 from pg_proc where proname='approve_ad_request') then
        raise exception 'FAIL 030-08: approve_ad_request missing';
    end if;
    if not exists (select 1 from pg_proc where proname='reject_ad_request') then
        raise exception 'FAIL 030-09: reject_ad_request missing';
    end if;
    if has_function_privilege('anon', 'public.approve_ad_request(uuid)', 'execute') then
        raise exception 'FAIL 030-10: anon can execute approve_ad_request';
    end if;

    -- Status + tier vocabularies are constrained.
    if not exists (
        select 1 from information_schema.check_constraints
        where constraint_name like 'ad_requests_status_check%'
    ) then
        raise exception 'FAIL 030-11: ad_requests.status check missing';
    end if;
    if not exists (
        select 1 from information_schema.check_constraints
        where constraint_name like 'ad_requests_tier_check%'
    ) then
        raise exception 'FAIL 030-12: ad_requests.tier check missing';
    end if;

    -- Authorization inside the RPC: with no operator claim in context the
    -- call must refuse before touching any row.
    begin
        perform public.approve_ad_request(gen_random_uuid());
        raise exception 'FAIL 030-13: approve_ad_request accepted a non-operator caller';
    exception when others then
        if sqlerrm not like '%not authorized%' then
            raise exception 'FAIL 030-13: approve_ad_request raised "%" instead of not authorized', sqlerrm;
        end if;
    end;

    raise notice 'PASS 030 SQL: all structural assertions OK';
end $$;
