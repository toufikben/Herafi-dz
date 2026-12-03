-- Evidence for 023: the 7-day auto-complete fallback cannot be reset by a write.
--
-- 015 dated the fallback off `service_requests.updated_at`, and `set_updated_at`
-- rewrites that column on ANY update. Reproduced against the live database:
--
--   SETUP craftsman write touched 1 row(s)
--   RESULT A row is now 0.00 days old by updated_at (was 10)
--   RESULT B requests completed by the fallback = 0
--   RESULT C status after the fallback = in_progress
--
-- The craftsman re-saves the job with the same status and the ten days behind it
-- disappear. Repeated every few days, the job never becomes completable, never
-- becomes reviewable, and the customer is locked in a request they cannot close:
-- 008 lets only the customer confirm completion, and it lets the owner keep the
-- row in `in_progress` forever.
--
-- The fallback must measure the time the job has actually been worked, at a
-- moment the parties cannot move. `in_progress_at` is stamped once by the server
-- when the row enters `in_progress` and is restored from OLD on any client write,
-- exactly like `completed_at` (019).
--
-- Rolled back at the end.

begin;

do $$
declare
    v_owner uuid := '11111111-1111-1111-1111-111111111111';
    v_cust  uuid := '33333333-3333-3333-3333-333333333333';
    v_craft uuid := '22222222-2222-2222-2222-222222222222';
    v_req   uuid := '99999999-9999-9999-9999-999999999999';
    v_req2  uuid := '77777777-7777-7777-7777-777777777777';
    v_started timestamptz;
    v_age   numeric;
    v_n     int;
begin
    insert into auth.users (id, email, encrypted_password, email_confirmed_at,
                            created_at, updated_at, raw_app_meta_data, raw_user_meta_data,
                            aud, role, confirmation_token, recovery_token,
                            email_change_token_new, email_change)
    values (v_owner, 'ac1@herafi.test', 'x', now(), now(), now(), '{}',
            '{"user_type":"CRAFTSMAN"}', 'authenticated', 'authenticated', '', '', '', ''),
           (v_cust, 'ac2@herafi.test', 'x', now(), now(), now(), '{}',
            '{"user_type":"CLIENT"}', 'authenticated', 'authenticated', '', '', '', '');

    insert into public.craftsmen (id, owner_id, name, phone, category_key, wilaya_code, status)
    values (v_craft, v_owner, 'AutoComplete Craft', '0555600001', 'plumbing', '16', 'published');

    -- 1) The customer opens the job and the craftsman starts working.
    insert into public.service_requests
        (id, client_request_id, customer_id, craftsman_id, description, status,
         category_key, wilaya_code)
    values (v_req, v_req, v_cust, v_craft, 'A job that has been running for ten days', 'open',
            'plumbing', '16');

    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_owner, 'role', 'authenticated')::text, true);
    update public.service_requests set status = 'in_progress' where id = v_req;
    reset role;
    perform set_config('request.jwt.claims', '', true);

    select in_progress_at into v_started from public.service_requests where id = v_req;
    if v_started is null then
        raise exception 'FAIL setup: starting the job did not stamp in_progress_at';
    end if;
    raise notice 'PASS setup: starting the job stamps in_progress_at';

    -- 2) Ten days pass. A trusted caller ages the row; the parties cannot.
    update public.service_requests
       set updated_at = now() - interval '10 days',
           in_progress_at = now() - interval '10 days'
     where id = v_req;

    -- 3) The craftsman re-saves the job. This is the move that used to reset the
    --    clock: 015 measured updated_at, and this write rewrites it.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_owner, 'role', 'authenticated')::text, true);
    update public.service_requests set status = 'in_progress' where id = v_req;
    get diagnostics v_n = row_count;
    reset role;
    if v_n <> 1 then
        raise exception 'FAIL setup: the craftsman could not re-save the job (% row(s))', v_n;
    end if;

    perform set_config('request.jwt.claims', '', true);
    select extract(epoch from (now() - in_progress_at)) into v_age
      from public.service_requests where id = v_req;
    if v_age < 9 * 86400 then
        raise exception 'FAIL case 1: the craftsman write moved the start clock to % days', round(v_age/86400.0, 2);
    end if;
    raise notice 'PASS case 1: a craftsman write cannot move the start clock';

    -- 4) The nightly fallback therefore still closes the job.
    v_n := public.auto_complete_stale_requests();
    if v_n < 1 then
        raise exception 'FAIL case 2: the fallback completed % request(s)', v_n;
    end if;
    if (select status from public.service_requests where id = v_req) <> 'completed' then
        raise exception 'FAIL case 3: the job is still %', (select status from public.service_requests where id = v_req);
    end if;
    raise notice 'PASS case 2: the fallback still closes a job the craftsman kept alive';

    -- 5) The fallback dates the completion it inflicts, so the blind window has
    --    a real starting point.
    if (select completed_at from public.service_requests where id = v_req) is null then
        raise exception 'FAIL case 4: the fallback completed the job without dating it';
    end if;
    raise notice 'PASS case 3: the fallback dates the completion it writes';

    -- 6) A genuinely fresh job is not swept up by the fallback: the customer
    --    opens it and the craftsman starts it just now.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    insert into public.service_requests
        (id, client_request_id, customer_id, craftsman_id, description, status,
         category_key, wilaya_code)
    values (v_req2, v_req2, v_cust, v_craft, 'A job that just started', 'open',
            'plumbing', '16');
    reset role;

    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_owner, 'role', 'authenticated')::text, true);
    update public.service_requests set status = 'in_progress' where id = v_req2;
    reset role;
    perform set_config('request.jwt.claims', '', true);

    v_n := public.auto_complete_stale_requests();
    if v_n <> 0 then
        raise exception 'FAIL case 5: the fallback closed % fresh job(s)', v_n;
    end if;
    if (select status from public.service_requests where id = v_req2) <> 'in_progress' then
        raise exception 'FAIL case 6: a fresh job was closed by the fallback';
    end if;
    raise notice 'PASS case 4: a fresh job is left alone';

    raise notice 'SUMMARY all cases passed';
end $$;

rollback;
