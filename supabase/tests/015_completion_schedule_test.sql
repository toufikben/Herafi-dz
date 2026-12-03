-- Evidence for 015: the 7-day fallback for completion and the 7-day reveal
-- window must actually run, and must be measured from a fixed moment.
--
-- Two defects.
--
-- 1. 003 defines auto_complete_stale_requests() and tries to schedule it, but at
--    the time it ran pg_cron was NOT installed, so it took the else branch and
--    only raised a notice. pg_cron was installed later (014). Consequence: the
--    fallback that lets a request reach 'completed' so both parties can review
--    has never executed once.
--
-- 2. review_is_revealed() measures the 7 days from service_requests.updated_at,
--    which set_updated_at() rewrites on ANY update. The reveal clock therefore
--    restarts whenever the row is touched, so a review can stay hidden forever
--    while the other party waits: the blind window becomes a permanent blindfold.
--
-- Every case runs inside a transaction that is rolled back.

begin;

do $$
declare
    v_customer uuid := gen_random_uuid();
    v_owner uuid := gen_random_uuid();
    v_craftsman uuid := gen_random_uuid();
    v_request uuid := gen_random_uuid();
    v_job integer;
    v_count integer;
begin
    -- Case 1: the auto-complete job is actually registered.
    select count(*) into v_job from cron.job where jobname = 'herafi-auto-complete';
    if v_job = 0 then
        raise exception 'FAIL case 1: herafi-auto-complete is not scheduled, so the 7-day fallback never runs';
    end if;
    raise notice 'PASS case 1: the auto-complete fallback is scheduled';

    insert into auth.users (instance_id, id, aud, role, email, encrypted_password,
        email_confirmed_at, created_at, updated_at, raw_app_meta_data, raw_user_meta_data,
        confirmation_token, recovery_token, email_change_token_new, email_change,
        email_change_token_current, reauthentication_token)
    values
        ('00000000-0000-0000-0000-000000000000', v_customer, 'authenticated', 'authenticated',
         'c-customer@herafi-sql-test.com', crypt('TestPass!2026', gen_salt('bf')),
         now(), now(), now(), '{"provider":"email","providers":["email"]}',
         jsonb_build_object('full_name', 'Clock Customer', 'user_type', 'customer'),
         '', '', '', '', '', ''),
        ('00000000-0000-0000-0000-000000000000', v_owner, 'authenticated', 'authenticated',
         'c-owner@herafi-sql-test.com', crypt('TestPass!2026', gen_salt('bf')),
         now(), now(), now(), '{"provider":"email","providers":["email"]}',
         jsonb_build_object('full_name', 'Clock Owner', 'user_type', 'craftsman'),
         '', '', '', '', '', '');

    insert into public.craftsmen (id, owner_id, name, category_key, wilaya_code, commune, phone, description)
    values (v_craftsman, v_owner, 'Clock Craftsman', 'plumbing', '16', 'Alger', '0550000011', '');

    -- Case 2: a request stuck in progress for eight days is completed by the
    -- fallback. updated_at is back-dated with the trigger off, which is the only
    -- way to simulate a row that has not been touched. Since 023 the fallback
    -- measures in_progress_at, so that is the clock to back-date.
    insert into public.service_requests
        (id, client_request_id, customer_id, craftsman_id, category_key, wilaya_code, commune, description, status)
    values
        (v_request, gen_random_uuid(), v_customer, v_craftsman, 'plumbing', '16', 'Alger', 'fuite au grenier', 'in_progress');

    alter table public.service_requests disable trigger requests_updated_at;
    update public.service_requests
       set updated_at = now() - interval '8 days',
           in_progress_at = now() - interval '8 days'
     where id = v_request;
    alter table public.service_requests enable trigger requests_updated_at;

    v_count := public.auto_complete_stale_requests();
    if v_count < 1 then
        raise exception 'FAIL case 2: the fallback completed % stale requests', v_count;
    end if;
    if (select status from public.service_requests where id = v_request) <> 'completed' then
        raise exception 'FAIL case 2: the stale request was not completed';
    end if;
    raise notice 'PASS case 2: the fallback completes a request stuck in progress for 7 days';

    -- Case 3: the reveal clock must not restart when the row is touched. A
    -- request completed eight days ago, then updated today, must still reveal.
    insert into public.service_requests
        (id, client_request_id, customer_id, craftsman_id, category_key, wilaya_code, commune, description, status)
    values
        (gen_random_uuid(), gen_random_uuid(), v_customer, v_craftsman, 'plumbing', '16', 'Alger', 'fuite au sous-sol', 'in_progress');

    alter table public.service_requests disable trigger requests_updated_at;
    update public.service_requests
       set status = 'completed', completed_at = now() - interval '8 days'
     where id = v_request;
    alter table public.service_requests enable trigger requests_updated_at;

    -- A later write on the same row: this is what corrupted the reveal window.
    update public.service_requests set commune = 'Alger Centre' where id = v_request;

    if not public.review_is_revealed(v_request) then
        raise exception 'FAIL case 3: the review is still hidden although the request was completed eight days ago';
    end if;
    raise notice 'PASS case 3: a later write does not restart the reveal clock';
end;
$$;

rollback;
