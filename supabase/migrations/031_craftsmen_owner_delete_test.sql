-- 031 verification. Run after 031_craftsmen_owner_delete.sql.
-- Every assertion raises an exception on failure. Read-only: it inspects
-- catalogs only, it touches no data rows.

do $$
begin
    -- The delete policy exists, scoped to authenticated owners.
    if not exists (
        select 1 from pg_policies
        where schemaname = 'public' and tablename = 'craftsmen'
          and policyname = 'owners can delete own craftsmen'
          and cmd = 'DELETE'
          and roles @> array['authenticated']
    ) then
        raise exception 'FAIL 031-01: owner delete policy missing';
    end if;

    -- The predicate must be the ownership check, not a permissive
    -- USING (true): someone else's row must stay undeletable.
    if not exists (
        select 1 from pg_policies
        where schemaname = 'public' and tablename = 'craftsmen'
          and policyname = 'owners can delete own craftsmen'
          and coalesce(qual, '') like '%owner_id%'
    ) then
        raise exception 'FAIL 031-02: delete policy does not check owner_id';
    end if;

    -- Table grant already existed since 006; assert it stays so the policy
    -- is actually reachable from PostgREST.
    if not has_table_privilege('authenticated', 'public.craftsmen', 'DELETE') then
        raise exception 'FAIL 031-03: authenticated lacks DELETE on craftsmen';
    end if;

    -- Anon must never delete craftsmen.
    if has_table_privilege('anon', 'public.craftsmen', 'DELETE') then
        raise exception 'FAIL 031-04: anon can DELETE craftsmen';
    end if;

    raise notice 'PASS 031 SQL: all structural assertions OK';
end $$;
