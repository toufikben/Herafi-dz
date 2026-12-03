-- Evidence for 020: the review edit clock is server-owned at insert too.
--
-- 017 froze `created_at` on UPDATE ("the 24-hour edit window is measured from
-- created_at, so both must be untouchable after the row exists") but left it
-- entirely client-supplied on INSERT. A reviewer could write:
--
--   insert into reviews (..., created_at = now() + interval '10 years')
--
-- which was accepted, and then:
--
--   created_at > now() - 24h  ->  true forever
--
-- The 24-hour edit window therefore never closed, the review could be rewritten
-- at will long after the other party had read it, and because every list orders
-- by `created_at desc` it also sat on top of the craftsman's profile
-- permanently. The same hole existed on `customer_reviews`.
--
-- The fix is the same rule the other trust columns already follow: on INSERT a
-- client gets the server clock, and on UPDATE the original value is restored.
--
-- Rolled back at the end.

begin;

do $$
declare
    v_owner uuid := '11111111-1111-1111-1111-111111111111';
    v_cust  uuid := '33333333-3333-3333-3333-333333333333';
    v_craft uuid := '22222222-2222-2222-2222-222222222222';
    v_req   uuid := '88888888-8888-8888-8888-888888888888';
    v_other uuid := '44444444-4444-4444-4444-444444444444';
    v_cr2   uuid := '55555555-5555-5555-5555-555555555555';
    v_req2  uuid := '99999999-9999-9999-9999-999999999999';
    v_ts    timestamptz;
    v_ok    boolean;
    v_err   text;
begin    insert into auth.users (id, email, encrypted_password, email_confirmed_at,
                            created_at, updated_at, raw_app_meta_data, raw_user_meta_data,
                            aud, role, confirmation_token, recovery_token,
                            email_change_token_new, email_change)
    values (v_owner, 'owner@herafi.test', 'x', now(), now(), now(), '{}',
            '{"user_type":"CRAFTSMAN"}', 'authenticated', 'authenticated', '', '', '', ''),
           (v_cust, 'cust@herafi.test', 'x', now(), now(), now(), '{}',
            '{"user_type":"CLIENT"}', 'authenticated', 'authenticated', '', '', '', ''),
           (v_other, 'other@herafi.test', 'x', now(), now(), now(), '{}',
            '{"user_type":"CRAFTSMAN"}', 'authenticated', 'authenticated', '', '', '', '');

    insert into public.craftsmen (id, owner_id, name, phone, category_key, wilaya_code, status)
    values (v_craft, v_owner, 'Craft One', '0555000001', 'plumbing', '16', 'published');

    -- A completed job old enough that the blind window is open.
    insert into public.service_requests
        (id, client_request_id, customer_id, craftsman_id, description, status,
         category_key, wilaya_code, completed_at)
    values (v_req, v_req, v_cust, v_craft, 'Fix the leaking kitchen sink', 'completed',
            'plumbing', '16', now() - interval '10 days');

    -- 1) A review cannot be dated into the future at insert.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    insert into public.reviews (craftsman_id, reviewer_id, score_ten, comment,
                                request_id, created_at)
    values (v_craft, v_cust, 1.0, 'terrible work', v_req, now() + interval '10 years');
    reset role;

    select created_at into v_ts from public.reviews
     where reviewer_id = v_cust and craftsman_id = v_craft;
    if v_ts > now() + interval '1 minute' then
        raise exception 'FAIL case 1: a review was dated into the future (%)', v_ts;
    end if;
    raise notice 'PASS case 1: a review is stamped with the server clock';

    -- 2) Therefore the 24-hour edit window actually closes.
    if now() - v_ts > interval '24 hours' then
        raise exception 'FAIL case 2: the fresh review was back-dated (%)', v_ts;
    end if;
    raise notice 'PASS case 2: the edit window starts now, not later';

    -- 3) The reviewer cannot push the clock forward afterwards either.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    update public.reviews set created_at = now() + interval '10 years'
     where reviewer_id = v_cust and craftsman_id = v_craft;
    reset role;
    select created_at into v_ts from public.reviews
     where reviewer_id = v_cust and craftsman_id = v_craft;
    if v_ts > now() + interval '1 minute' then
        raise exception 'FAIL case 3: the review clock was moved forward (%)', v_ts;
    end if;
    raise notice 'PASS case 3: created_at cannot move forward on update';

    -- 4) A back-dated review is also refused: it would hide an old verdict
    --    beneath newer ones while escaping the edit window in the other direction.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_owner, 'role', 'authenticated')::text, true);
    insert into public.customer_reviews (request_id, customer_id, craftsman_id,
                                         reviewer_id, score, created_at)
    values (v_req, v_cust, v_craft, v_owner, 1.0, now() + interval '10 years');
    reset role;

    select created_at into v_ts from public.customer_reviews
     where reviewer_id = v_owner and request_id = v_req;
    if v_ts > now() + interval '1 minute' then
        raise exception 'FAIL case 4: a customer_review was dated into the future (%)', v_ts;
    end if;
    raise notice 'PASS case 4: customer_reviews get the server clock too';

    -- 5) Server-side code keeps its explicit value: the reveal job and data
    --    repair backfill historical rows, and must still be able to date them.
    --    Trusted code runs with no JWT, so the claims are cleared first; a
    --    second craftsman is used so the self-review guard does not fire.
    reset role;
    perform set_config('request.jwt.claims', '', true);

    insert into public.craftsmen (id, owner_id, name, phone, category_key, wilaya_code, status)
    values (v_cr2, v_other, 'Craft Two', '0555000002', 'plumbing', '16', 'published');

    insert into public.service_requests
        (id, client_request_id, customer_id, craftsman_id, description, status,
         category_key, wilaya_code, completed_at)
    values (v_req2, v_req2, v_cust, v_cr2, 'Second completed job for the backfill', 'completed',
            'plumbing', '16', now() - interval '10 days');

    v_ok := false;
    begin
        insert into public.reviews (craftsman_id, reviewer_id, score_ten, comment,
                                    request_id, created_at)
        values (v_cr2, v_cust, 9.0, 'backfilled', v_req2, now() - interval '400 days');
        v_ok := true;
    exception when others then
        v_err := sqlerrm;
        v_ok := false;
    end;
    if not v_ok then
        raise exception 'FAIL case 5: trusted code can no longer date a review (%)', v_err;
    end if;
    select created_at into v_ts from public.reviews
     where reviewer_id = v_cust and comment = 'backfilled';
    if v_ts > now() - interval '300 days' then
        raise exception 'FAIL case 5: the explicit timestamp was overwritten (%)', v_ts;
    end if;
    raise notice 'PASS case 5: trusted code keeps an explicit timestamp';

    raise notice 'SUMMARY all cases passed';
end;
$$;

rollback;
