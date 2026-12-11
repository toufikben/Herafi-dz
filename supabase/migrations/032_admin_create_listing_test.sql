-- 032 verification. Run after 032_admin_create_listing.sql.
-- Every assertion raises an exception on failure. Read-only: it inspects
-- catalogs and calls the RPC expecting refusal, it inserts nothing into
-- sponsored_listings (the operator-claims call below uses an invalid tier,
-- which is rejected before any insert).

do $$
begin
    -- Function exists with the expected signature.
    if not exists (
        select 1 from pg_proc
        where proname = 'admin_create_sponsored_listing'
    ) then
        raise exception 'FAIL 032-01: admin_create_sponsored_listing missing';
    end if;

    -- Anon cannot execute it at all.
    if has_function_privilege('anon', 'public.admin_create_sponsored_listing(uuid, text)', 'execute') then
        raise exception 'FAIL 032-02: anon can execute admin_create_sponsored_listing';
    end if;

    -- Authenticated can execute (the operator check inside decides).
    if not has_function_privilege('authenticated', 'public.admin_create_sponsored_listing(uuid, text)', 'execute') then
        raise exception 'FAIL 032-03: authenticated lacks EXECUTE on admin_create_sponsored_listing';
    end if;

    -- No operator claim in context: must refuse before touching any row.
    begin
        perform public.admin_create_sponsored_listing(gen_random_uuid(), 'wilaya');
        raise exception 'FAIL 032-04: RPC accepted a non-operator caller';
    exception when others then
        if sqlerrm not like '%not authorized%' then
            raise exception 'FAIL 032-04: RPC raised "%" instead of not authorized', sqlerrm;
        end if;
    end;

    -- With operator claims present, an invalid tier is rejected before insert.
    perform set_config('request.jwt.claims',
        '{"email":"www.toufik.bendjeddah@gmail.com","role":"authenticated"}', true);
    begin
        perform public.admin_create_sponsored_listing(gen_random_uuid(), 'galactic');
        raise exception 'FAIL 032-05: RPC accepted an invalid tier';
    exception when others then
        if sqlerrm not like '%invalid tier%' then
            raise exception 'FAIL 032-05: RPC raised "%" instead of invalid tier', sqlerrm;
        end if;
    end;

    raise notice 'PASS 032 SQL: all structural assertions OK';
end $$;
