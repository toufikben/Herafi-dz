-- P2 behavioral verification for 004 + 005. Runs against herafi-dz.
-- Prints PASS/FAIL per assertion; the whole script rolls back so no test data
-- is left behind. Run with: node supabase/migrations/005_p2_blind_reviews_test.sql
-- (executed through the pg client, it is plain SQL).

begin;

create temp table p2_results(check_name text, passed boolean, detail text) on commit drop;

-- Fixtures -------------------------------------------------------------
do $$
declare
    v_owner    uuid := gen_random_uuid();
    v_cust     uuid := gen_random_uuid();
    v_third    uuid := gen_random_uuid();
    v_crafts   uuid := gen_random_uuid();
    v_req      uuid := gen_random_uuid();
    v_visible  int;
begin
    -- profiles: a craftsman account, a customer, an unrelated third user
    -- (profiles.id references auth.users, so the accounts are created first)
    insert into auth.users (instance_id, id, aud, role, email, encrypted_password, email_confirmed_at, created_at, updated_at, raw_app_meta_data, raw_user_meta_data)
    values
        ('00000000-0000-0000-0000-000000000000', v_owner, 'authenticated', 'authenticated', 'p2owner@test.local', 'x', now(), now(), now(), '{}', '{}'),
        ('00000000-0000-0000-0000-000000000000', v_cust,  'authenticated', 'authenticated', 'p2cust@test.local',  'x', now(), now(), now(), '{}', '{}'),
        ('00000000-0000-0000-0000-000000000000', v_third, 'authenticated', 'authenticated', 'p2third@test.local', 'x', now(), now(), now(), '{}', '{}')
    on conflict (id) do nothing;

    insert into public.profiles (id, display_name, role) values
        (v_owner, 'P2 Owner', 'craftsman'),
        (v_cust,  'P2 Customer', 'customer'),
        (v_third, 'P2 Third', 'customer')
    on conflict (id) do nothing;

    insert into public.craftsmen (id, owner_id, name, category_key, wilaya_code, commune, phone, status)
    values (v_crafts, v_owner, 'P2 Blind Craftsman', 'BUILDER', '16', 'Alger', '+213555000111', 'published')
    on conflict (id) do nothing;

    insert into public.service_requests (id, customer_id, craftsman_id, category_key, wilaya_code, commune, description, status)
    values (v_req, v_cust, v_crafts, 'BUILDER', '16', 'Alger', 'p2 blind review fixture', 'completed')
    on conflict (id) do nothing;

    -- craftsmans review of the customer (the other half of the pair)
    insert into public.customer_reviews (request_id, customer_id, craftsman_id, reviewer_id, score, comment)
    values (v_req, v_cust, v_crafts, v_owner, 8.0, 'clear brief')
    on conflict do nothing;

    -- customer reviews the craftsman; the pair is now complete.
    insert into public.reviews (craftsman_id, reviewer_id, score_ten, comment, request_id, reviewer_name)
    values (v_crafts, v_cust, 9.0, 'good work', v_req, 'P2 Customer')
    on conflict do nothing;

    perform set_config('p2.crafts', v_crafts::text, true);
    perform set_config('p2.req', v_req::text, true);
    perform set_config('p2.cust', v_cust::text, true);
    perform set_config('p2.third', v_third::text, true);
    perform set_config('p2.owner', v_owner::text, true);
end $$;

-- 1) An unrelated third user cannot read the customer review (P2-07)
do $$
declare v int; v_third uuid := current_setting('p2.third')::uuid;
begin
    perform set_config('request.jwt.claim.sub', v_third::text, true);
    set local role authenticated;
    select count(*) into v from public.customer_reviews;
    reset role;
    insert into p2_results values ('P2-07 third user sees no customer reviews', v = 0, 'rows=' || v);
end $$;

-- 2) The craftsman who owns the request can read it
do $$
declare v int; v_owner uuid := current_setting('p2.owner')::uuid;
begin
    perform set_config('request.jwt.claim.sub', v_owner::text, true);
    set local role authenticated;
    select count(*) into v from public.customer_reviews;
    reset role;
    insert into p2_results values ('P2-07 craftsman of the request can read it', v = 1, 'rows=' || v);
end $$;

-- 3) Blind reviews (P2-08): while only one side has reviewed, an unrelated
--    user must see nothing; after the pair is complete, the review is revealed.
do $$
declare v_before int; v_after int;
        v_third  uuid := current_setting('p2.third')::uuid;
        v_cust   uuid := current_setting('p2.cust')::uuid;
        v_owner  uuid := current_setting('p2.owner')::uuid;
        v_crafts uuid := current_setting('p2.crafts')::uuid;
        v_req    uuid := gen_random_uuid();
begin
    -- clear the impersonated JWT so the self-review guard sees an anonymous
    -- writer; fixtures are inserted as the superuser, not as a party.
    perform set_config('request.jwt.claim.sub', '', true);

    -- a second, completed request that only the customer has reviewed so far
    insert into public.service_requests (id, customer_id, craftsman_id, category_key, wilaya_code, commune, description, status)
    values (v_req, v_cust, v_crafts, 'BUILDER', '16', 'Alger', 'p2 blind pair fixture', 'completed');

    insert into public.reviews (craftsman_id, reviewer_id, score_ten, comment, request_id)
    values (v_crafts, v_cust, 7.0, 'only one side reviewed', v_req);

    perform set_config('request.jwt.claim.sub', v_third::text, true);
    set local role authenticated;
    select count(*) into v_before from public.reviews where request_id = v_req;
    reset role;

    -- the craftsman answers on the same request: the pair is complete
    insert into public.customer_reviews (request_id, customer_id, craftsman_id, reviewer_id, score, comment)
    values (v_req, v_cust, v_crafts, v_owner, 8.0, 'customer replied');

    perform set_config('request.jwt.claim.sub', v_third::text, true);
    set local role authenticated;
    select count(*) into v_after from public.reviews where request_id = v_req;
    reset role;

    insert into p2_results values
        ('P2-08 review hidden until both sides reviewed', v_before = 0, 'before=' || v_before),
        ('P2-08 review revealed once the pair completes', v_after = 1, 'after=' || v_after);
end $$;

-- 4) A review on a non-completed request is rejected (P2-04)
do $$
declare v_req2 uuid := gen_random_uuid();
        v_cust uuid := current_setting('p2.cust')::uuid;
        v_crafts uuid := current_setting('p2.crafts')::uuid;
        v_ok boolean := false;
begin
    insert into public.service_requests (id, customer_id, craftsman_id, category_key, wilaya_code, commune, description, status)
    values (v_req2, v_cust, v_crafts, 'BUILDER', '16', 'Alger', 'p2 open request', 'open');
    begin
        insert into public.reviews (craftsman_id, reviewer_id, score_ten, comment, request_id)
        values (v_crafts, v_cust, 9.0, 'should fail', v_req2);
    exception when others then
        v_ok := true;
    end;
    insert into p2_results values ('P2-04 review requires a completed request', v_ok, 'rejected=' || v_ok);
end $$;

-- 5) Edits after 24 hours are blocked (P2-09)
do $$
declare v_req uuid := current_setting('p2.req')::uuid;
        v_cust uuid := current_setting('p2.cust')::uuid;
        v_updated int := 0;
begin
    -- age the existing review past the edit window
    update public.reviews set created_at = now() - interval '30 hours'
     where request_id = v_req and reviewer_id = v_cust;

    perform set_config('request.jwt.claim.sub', v_cust::text, true);
    set local role authenticated;
    update public.reviews set comment = 'edited too late'
     where request_id = v_req and reviewer_id = v_cust;
    get diagnostics v_updated = row_count;
    reset role;

    insert into p2_results values ('P2-09 edit after 24h is blocked', v_updated = 0, 'updated=' || v_updated);
end $$;

-- 6) Verified-only average (P2-10): a legacy, unverified row must not move it
do $$
declare v_before numeric; v_after numeric;
        v_count_before int; v_count_after int;
        v_crafts uuid := current_setting('p2.crafts')::uuid;
        v_legacy uuid := gen_random_uuid();
begin
    select rating_score, rating_count into v_before, v_count_before
      from public.craftsmen where id = v_crafts;

    insert into auth.users (instance_id, id, aud, role, email, encrypted_password, email_confirmed_at, created_at, updated_at, raw_app_meta_data, raw_user_meta_data)
    values ('00000000-0000-0000-0000-000000000000', v_legacy, 'authenticated', 'authenticated', 'p2legacy@test.local', 'x', now(), now(), now(), '{}', '{}')
    on conflict (id) do nothing;
    insert into public.profiles (id, display_name, role) values (v_legacy, 'P2 Legacy', 'customer')
    on conflict (id) do nothing;

    insert into public.reviews (craftsman_id, reviewer_id, score_ten, comment, is_verified)
    values (v_crafts, v_legacy, 1.0, 'legacy import', false);

    select rating_score, rating_count into v_after, v_count_after
      from public.craftsmen where id = v_crafts;

    insert into p2_results values
        ('P2-10 legacy unverified review does not move the average',
         v_before is not distinct from v_after and v_count_before = v_count_after,
         'before=' || v_before || '/' || v_count_before || ' after=' || v_after || '/' || v_count_after);
end $$;

-- 7) One review per request, not one per craftsman (P2-03):
--    the same customer may review the same craftsman on a second job.
do $$
declare v_cust uuid := current_setting('p2.cust')::uuid;
        v_crafts uuid := current_setting('p2.crafts')::uuid;
        v_req3 uuid := gen_random_uuid();
        v_ok boolean := false;
begin
    insert into public.service_requests (id, customer_id, craftsman_id, category_key, wilaya_code, commune, description, status)
    values (v_req3, v_cust, v_crafts, 'BUILDER', '16', 'Alger', 'p2 second job', 'completed');

    begin
        insert into public.reviews (craftsman_id, reviewer_id, score_ten, comment, request_id)
        values (v_crafts, v_cust, 6.0, 'second job', v_req3);
        v_ok := true;
    exception when unique_violation then
        v_ok := false;
    end;

    insert into p2_results values
        ('P2-03 same customer can review a second request', v_ok, 'inserted=' || v_ok);
end $$;

-- 8) ...but the same request cannot be reviewed twice
do $$
declare v_cust uuid := current_setting('p2.cust')::uuid;
        v_crafts uuid := current_setting('p2.crafts')::uuid;
        v_req uuid := current_setting('p2.req')::uuid;
        v_rejected boolean := false;
begin
    begin
        insert into public.reviews (craftsman_id, reviewer_id, score_ten, comment, request_id)
        values (v_crafts, v_cust, 5.0, 'duplicate', v_req);
    exception when unique_violation then
        v_rejected := true;
    end;
    insert into p2_results values
        ('P2-03 the same request cannot be reviewed twice', v_rejected, 'rejected=' || v_rejected);
end $$;

select check_name, case when passed then 'PASS' else 'FAIL' end as result, detail from p2_results order by check_name;

rollback;
