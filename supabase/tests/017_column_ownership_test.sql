-- Evidence for 017: a signed-in user must not be able to write server-owned
-- columns, and an anonymous visitor must not own the database.
--
-- The escalation is real and was reproduced against the live project:
--
--   craftsmen after self-update: {"is_verified":true,"rating_score":"10.0","rating_count":99}
--   profile after self-update:   {"role":"admin","customer_rating_score":"10.0",...}
--   completed_at after backdate: {"completed_at":"2026-11-02...","age":{"days":30}}
--   review after tamper:         {"future":true,"is_verified":true}
--
-- and `truncate` as `anon` succeeded outright.
--
-- Every case runs inside a transaction that is rolled back, so the live data is
-- untouched.
--
-- Usage: set the two seeded users' ids in v_owner / v_cust, or let the script
-- create them (it does, and removes them on rollback).

begin;

do $$
declare
    v_owner uuid := '11111111-1111-1111-1111-111111111111';
    v_cust uuid := '33333333-3333-3333-3333-333333333333';
    v_craft uuid := '22222222-2222-2222-2222-222222222222';
    v_req uuid := '44444444-4444-4444-4444-444444444444';
    v_val numeric;
    v_bool boolean;
    v_txt text;
    v_ts timestamptz;
    v_ok boolean;
begin
    insert into auth.users (id, email, encrypted_password, email_confirmed_at,
                            created_at, updated_at, raw_app_meta_data, raw_user_meta_data,
                            aud, role, confirmation_token, recovery_token,
                            email_change_token_new, email_change)
    values (v_owner, 'owner@herafi.test', 'x', now(), now(), now(), '{}',
            '{"user_type":"CRAFTSMAN"}', 'authenticated', 'authenticated', '', '', '', ''),
           (v_cust, 'cust@herafi.test', 'x', now(), now(), now(), '{}',
            '{"user_type":"CLIENT"}', 'authenticated', 'authenticated', '', '', '', '');

    insert into public.craftsmen (id, owner_id, name, phone, category_key, wilaya_code, status, is_verified)
    values (v_craft, v_owner, 'Craft Name', '0555000001', 'plumbing', '16', 'published', false);

    insert into public.service_requests (id, customer_id, craftsman_id, description, status,
                                         category_key, wilaya_code, completed_at)
    values (v_req, v_cust, v_craft, 'Fix the leaking kitchen sink please', 'completed',
            'plumbing', '16', now());

    insert into public.reviews (id, craftsman_id, reviewer_id, score_ten, request_id, is_verified)
    values (gen_random_uuid(), v_craft, v_cust, 9, v_req, true);

    -- ---------------------------------------------------------------------
    -- 1) anon must not be able to wipe the database.
    -- ---------------------------------------------------------------------
    v_ok := false;
    begin
        set local role anon;
        execute 'truncate public.service_requests, public.craftsmen, public.reviews cascade';
        set local role postgres;
        v_ok := true;
    exception when insufficient_privilege then
        set local role postgres;
        v_ok := false;
    end;
    if v_ok then
        raise exception 'FAIL case 1: anon truncated the database';
    end if;
    raise notice 'PASS case 1: anon cannot TRUNCATE the tables';

    -- ---------------------------------------------------------------------
    -- 2) A craftsman cannot verify himself.
    -- ---------------------------------------------------------------------
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_owner, 'role', 'authenticated')::text, true);
    update public.craftsmen set is_verified = true, rating_score = 10.0, rating_count = 99
     where id = v_craft;
    reset role;
    select is_verified, rating_score, rating_count into v_bool, v_val, v_txt
      from public.craftsmen where id = v_craft;
    if v_bool is true then
        raise exception 'FAIL case 2: a craftsman granted himself the verified badge';
    end if;
    if v_val <> 0 then
        raise exception 'FAIL case 2: a craftsman set his own rating to %', v_val;
    end if;
    if v_txt::int <> 0 then
        raise exception 'FAIL case 2: a craftsman set his own rating count to %', v_txt;
    end if;
    raise notice 'PASS case 2: the verified badge and rating are server-owned';

    -- ---------------------------------------------------------------------
    -- 3) A user cannot promote himself to admin, nor fake his customer rating.
    -- ---------------------------------------------------------------------
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    update public.profiles set role = 'admin', customer_rating_score = 10.0,
                              customer_rating_count = 50
     where id = v_cust;
    reset role;
    select role, customer_rating_count into v_txt, v_val from public.profiles where id = v_cust;
    if v_txt = 'admin' then
        raise exception 'FAIL case 3: a user promoted himself to admin';
    end if;
    if v_val <> 0 then
        raise exception 'FAIL case 3: a user faked his customer rating count to %', v_val;
    end if;
    raise notice 'PASS case 3: role and customer rating are server-owned';

    -- ---------------------------------------------------------------------
    -- 4) A customer cannot backdate completed_at to escape the blind window.
    -- ---------------------------------------------------------------------
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    update public.service_requests set completed_at = now() - interval '30 days'
     where id = v_req;
    reset role;
    select completed_at into v_ts from public.service_requests where id = v_req;
    if v_ts < now() - interval '1 day' then
        raise exception 'FAIL case 4: completed_at was backdated to %, which reveals the review early', v_ts;
    end if;
    raise notice 'PASS case 4: completed_at is frozen once set';

    -- ---------------------------------------------------------------------
    -- 5) A reviewer cannot rewrite created_at to keep the 24h edit window open.
    -- ---------------------------------------------------------------------
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    update public.reviews set created_at = now() + interval '365 days'
     where request_id = v_req;
    reset role;
    select created_at into v_ts from public.reviews where request_id = v_req;
    if v_ts > now() then
        raise exception 'FAIL case 5: created_at was moved into the future (%)', v_ts;
    end if;
    raise notice 'PASS case 5: the review edit clock cannot be rewritten';

    -- ---------------------------------------------------------------------
    -- 6) An anonymous visitor cannot run the scheduled maintenance jobs.
    -- ---------------------------------------------------------------------
    v_ok := false;
    begin
        set local role anon;
        execute 'select public.auto_complete_stale_requests()';
        set local role postgres;
        v_ok := true;
    exception when insufficient_privilege then
        set local role postgres;
        v_ok := false;
    end;
    if v_ok then
        raise exception 'FAIL case 6: anon ran the auto-complete job';
    end if;
    raise notice 'PASS case 6: the maintenance jobs are not callable by visitors';

    -- ---------------------------------------------------------------------
    -- 7) The legitimate writes must still work.
    -- ---------------------------------------------------------------------
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_owner, 'role', 'authenticated')::text, true);
    update public.craftsmen set name = 'Craft Name Two', phone = '0555000002',
                                description = 'A plumber', is_available = true
     where id = v_craft;
    reset role;
    select name into v_txt from public.craftsmen where id = v_craft;
    if v_txt <> 'Craft Name Two' then
        raise exception 'FAIL case 7: a craftsman can no longer edit his own listing';
    end if;

    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    update public.reviews set comment = 'Excellent work' where request_id = v_req;
    reset role;
    select comment into v_txt from public.reviews where request_id = v_req;
    if v_txt <> 'Excellent work' then
        raise exception 'FAIL case 7: a reviewer can no longer edit his review inside 24h';
    end if;

    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    update public.profiles set display_name = 'Customer Two', phone = '0666000000'
     where id = v_cust;
    reset role;
    select display_name into v_txt from public.profiles where id = v_cust;
    if v_txt <> 'Customer Two' then
        raise exception 'FAIL case 7: a user can no longer edit his own profile';
    end if;
    raise notice 'PASS case 7: legitimate edits still work';

    raise notice 'SUMMARY all cases passed';
end;
$$;

rollback;
