-- P2 SQL verification. Run after 002_p2_reviews.sql.
-- Every assertion raises an exception on failure.

do $$
begin
    if not exists (select 1 from pg_tables where schemaname='public' and tablename='customer_reviews' and rowsecurity) then
        raise exception 'FAIL P2-01: customer_reviews table/RLS missing';
    end if;
    if not exists (select 1 from information_schema.columns where table_name='reviews' and column_name='request_id') then
        raise exception 'FAIL P2-01: reviews.request_id missing';
    end if;
    if not exists (select 1 from information_schema.columns where table_name='reviews' and column_name='is_verified') then
        raise exception 'FAIL P2-10: reviews.is_verified missing';
    end if;
    if not exists (select 1 from information_schema.columns where table_name='profiles' and column_name='customer_rating_score') then
        raise exception 'FAIL P2-06: profiles.customer_rating_score missing';
    end if;
    if not exists (select 1 from pg_indexes where indexname='reviews_request_reviewer_unique_idx') then
        raise exception 'FAIL P2-03: request reviewer uniqueness missing';
    end if;
    if not exists (select 1 from information_schema.triggers where trigger_name='reviews_request_guard') then
        raise exception 'FAIL P2-04: completed-request guard missing';
    end if;
    if not exists (select 1 from pg_policies where tablename='customer_reviews' and policyname='craftsmen can create customer reviews') then
        raise exception 'FAIL P2-05: customer review insert policy missing';
    end if;
    if not exists (select 1 from pg_proc where proname='refresh_craftsman_rating'
                   and pg_get_functiondef(oid) like '%is_verified%') then
        raise exception 'FAIL P2-10: rating refresh does not filter verified reviews';
    end if;
    raise notice 'PASS P2 SQL: all structural assertions OK';
end $$;
