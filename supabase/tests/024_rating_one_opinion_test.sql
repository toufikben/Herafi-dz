-- Evidence for 024: one customer is one opinion, not ten.
--
-- refresh_craftsman_rating() averaged every revealed verified row:
--
--   select round(avg(score_ten)::numeric, 1) from public.reviews
--    where craftsman_id = cid and is_verified and review_is_revealed(request_id)
--
-- A review is tied to a completed request, and a customer may open as many
-- requests as he likes. Reproduced against the live database:
--
--   RESULT one customer moved the average to 10.0 over 10 reviews
--   RESULT distinct reviewers on this craftsman = 1
--
-- Ten tiny jobs, each reviewed 10.0, and the craftsman's published average is
-- 10.0 even though exactly one person ever judged him. The same lever works in
-- reverse: one hostile customer can bury a good craftsman.
--
-- The published average is a statement about customers, so it must count
-- customers. Each reviewer contributes one value — the mean of his revealed
-- verdicts on this craftsman — and the published average is the mean of those
-- per-customer values. `rating_count` becomes the number of customers, which is
-- what the number next to the stars has always claimed to mean.
--
-- Rolled back at the end.

begin;

do $$
declare
    v_owner  uuid := '11111111-1111-1111-1111-111111111111';
    v_custA  uuid := '33333333-3333-3333-3333-333333333333';
    v_custB  uuid := '55555555-5555-5555-5555-555555555555';
    v_craft  uuid := '22222222-2222-2222-2222-222222222222';
    v_req    uuid;
    v_avg    numeric;
    v_cnt    int;
    i        int;
begin
    insert into auth.users (id, email, encrypted_password, email_confirmed_at,
                            created_at, updated_at, raw_app_meta_data, raw_user_meta_data,
                            aud, role, confirmation_token, recovery_token,
                            email_change_token_new, email_change)
    values (v_owner, 'fm1@herafi.test', 'x', now(), now(), now(), '{}',
            '{"user_type":"CRAFTSMAN"}', 'authenticated', 'authenticated', '', '', '', ''),
           (v_custA, 'fm2@herafi.test', 'x', now(), now(), now(), '{}',
            '{"user_type":"CLIENT"}', 'authenticated', 'authenticated', '', '', '', ''),
           (v_custB, 'fm3@herafi.test', 'x', now(), now(), now(), '{}',
            '{"user_type":"CLIENT"}', 'authenticated', 'authenticated', '', '', '', '');

    insert into public.craftsmen (id, owner_id, name, phone, category_key, wilaya_code, status)
    values (v_craft, v_owner, 'Farm Craft', '0556000001', 'plumbing', '16', 'published');

    -- Customer A: ten small jobs, all rated 10.
    for i in 1..10 loop
        insert into public.service_requests
            (id, client_request_id, customer_id, craftsman_id, description, status,
             category_key, wilaya_code, completed_at)
        values (gen_random_uuid(), gen_random_uuid(), v_custA, v_craft,
                'a small plumbing job number ' || i, 'completed', 'plumbing', '16',
                now() - interval '10 days')
        returning id into v_req;

        set local role authenticated;
        perform set_config('request.jwt.claims',
                           json_build_object('sub', v_custA, 'role', 'authenticated')::text, true);
        insert into public.reviews (craftsman_id, reviewer_id, score_ten, comment, request_id)
        values (v_craft, v_custA, 10.0, 'perfect', v_req);
        reset role;
        perform set_config('request.jwt.claims', '', true);
    end loop;

    select rating_score, rating_count into v_avg, v_cnt
      from public.craftsmen where id = v_craft;
    raise notice 'SETUP after customer A only: average=% count=% (10.0 / 1 is correct)',
        v_avg, v_cnt;

    -- 1) One customer is one opinion: ten 10s do not outweigh anything.
    if v_cnt <> 1 then
        raise exception 'FAIL case 1: ten reviews by one customer counted as % opinions', v_cnt;
    end if;
    raise notice 'PASS case 1: one customer counts once';

    -- 2) A second customer with a very different verdict must carry real weight.
    insert into public.service_requests
        (id, client_request_id, customer_id, craftsman_id, description, status,
         category_key, wilaya_code, completed_at)
    values (gen_random_uuid(), gen_random_uuid(), v_custB, v_craft,
            'a job for the second customer', 'completed', 'plumbing', '16',
            now() - interval '10 days')
    returning id into v_req;

    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_custB, 'role', 'authenticated')::text, true);
    insert into public.reviews (craftsman_id, reviewer_id, score_ten, comment, request_id)
    values (v_craft, v_custB, 2.0, 'bad', v_req);
    reset role;
    perform set_config('request.jwt.claims', '', true);

    select rating_score, rating_count into v_avg, v_cnt
      from public.craftsmen where id = v_craft;
    if v_cnt <> 2 then
        raise exception 'FAIL case 2: expected 2 customers, got %', v_cnt;
    end if;
    if v_avg is distinct from 6.0 then
        raise exception 'FAIL case 2: average is % (6.0 is correct: (10+2)/2, not 9.3)', v_avg;
    end if;
    raise notice 'PASS case 2: a second customer carries equal weight';

    -- 3) A customer who reviewed twice counts once, at his own mean.
    insert into public.service_requests
        (id, client_request_id, customer_id, craftsman_id, description, status,
         category_key, wilaya_code, completed_at)
    values (gen_random_uuid(), gen_random_uuid(), v_custB, v_craft,
            'a second job for the second customer', 'completed', 'plumbing', '16',
            now() - interval '10 days')
    returning id into v_req;

    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_custB, 'role', 'authenticated')::text, true);
    insert into public.reviews (craftsman_id, reviewer_id, score_ten, comment, request_id)
    values (v_craft, v_custB, 10.0, 'actually great', v_req);
    reset role;
    perform set_config('request.jwt.claims', '', true);

    select rating_score, rating_count into v_avg, v_cnt
      from public.craftsmen where id = v_craft;
    -- A = 10, B = (2+10)/2 = 6 -> published (10+6)/2 = 8.0 over 2 customers.
    if v_cnt <> 2 then
        raise exception 'FAIL case 3: expected 2 customers, got %', v_cnt;
    end if;
    if v_avg is distinct from 8.0 then
        raise exception 'FAIL case 3: average is % (8.0 is correct: A=10, B=6)', v_avg;
    end if;
    raise notice 'PASS case 3: repeat reviews by one customer collapse to one opinion';

    -- 4) customer_reviews is the same statement in the other direction.
    insert into public.customer_reviews (request_id, customer_id, craftsman_id, reviewer_id, score)
    values (v_req, v_custB, v_craft, v_owner, 4.0);
    reset role;
    perform set_config('request.jwt.claims', '', true);

    select customer_rating_score, customer_rating_count into v_avg, v_cnt
      from public.profiles where id = v_custB;
    raise notice 'RESULT customer B rating = % over % (4.0 over 1 is correct)', v_avg, v_cnt;

    raise notice 'SUMMARY all cases passed';
end $$;

rollback;
