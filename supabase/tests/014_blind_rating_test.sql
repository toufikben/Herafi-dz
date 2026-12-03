-- Evidence for 014: a blind review must not move the published average before
-- it is revealed.
--
-- 002's refresh_craftsman_rating() aggregated every verified review:
--
--     select round(avg(score_ten),1) from public.reviews where craftsman_id=cid and is_verified
--
-- and craftsmen.rating_score / rating_count are readable by anyone. So the
-- moment ONE side reviewed, the other side (and the public) could poll the
-- craftsman row, see the count go up and the average shift, and recover the
-- hidden score: new_avg * new_count - old_avg * old_count.
--
-- That defeats the blind window enforced on the review text by
-- review_is_revealed(). The aggregate must follow the same rule.
--
-- Every case runs inside a transaction that is rolled back.

begin;

do $$
declare
    v_customer uuid := gen_random_uuid();
    v_owner uuid := gen_random_uuid();
    v_craftsman uuid := gen_random_uuid();
    v_request uuid := gen_random_uuid();
    v_request2 uuid := gen_random_uuid();
    v_request3 uuid := gen_random_uuid();
    v_count integer;
    v_score numeric;
begin
    insert into auth.users (instance_id, id, aud, role, email, encrypted_password,
        email_confirmed_at, created_at, updated_at, raw_app_meta_data, raw_user_meta_data,
        confirmation_token, recovery_token, email_change_token_new, email_change,
        email_change_token_current, reauthentication_token)
    values
        ('00000000-0000-0000-0000-000000000000', v_customer, 'authenticated', 'authenticated',
         'b-customer@herafi-sql-test.com', crypt('TestPass!2026', gen_salt('bf')),
         now(), now(), now(), '{"provider":"email","providers":["email"]}',
         jsonb_build_object('full_name', 'Blind Customer', 'user_type', 'customer'),
         '', '', '', '', '', ''),
        ('00000000-0000-0000-0000-000000000000', v_owner, 'authenticated', 'authenticated',
         'b-owner@herafi-sql-test.com', crypt('TestPass!2026', gen_salt('bf')),
         now(), now(), now(), '{"provider":"email","providers":["email"]}',
         jsonb_build_object('full_name', 'Blind Owner', 'user_type', 'craftsman'),
         '', '', '', '', '', '');

    insert into public.craftsmen (id, owner_id, name, category_key, wilaya_code, commune, phone, description)
    values (v_craftsman, v_owner, 'Blind Craftsman', 'plumbing', '16', 'Alger', '0550000010', '');

    insert into public.service_requests
        (id, client_request_id, customer_id, craftsman_id, category_key, wilaya_code, commune, description, status)
    values
        (v_request, gen_random_uuid(), v_customer, v_craftsman, 'plumbing', '16', 'Alger', 'fuite dans la cuisine', 'completed'),
        (v_request2, gen_random_uuid(), v_customer, v_craftsman, 'plumbing', '16', 'Alger', 'fuite dans la salle de bain', 'completed');

    -- Case 1: the customer reviews; the review is not revealed yet, so the
    -- published average must not move.
    insert into public.reviews (craftsman_id, reviewer_id, score_ten, comment, request_id)
    values (v_craftsman, v_customer, 2.0, 'hidden until revealed', v_request);

    select rating_count, rating_score into v_count, v_score
    from public.craftsmen where id = v_craftsman;

    if v_count <> 0 or v_score <> 0 then
        raise exception 'FAIL case 1: the hidden review already moved the published rating (count=%, score=%)', v_count, v_score;
    end if;
    raise notice 'PASS case 1: a hidden review does not move the published average';

    -- Case 2: the craftsman answers on the same request. Both sides reviewed,
    -- so review_is_revealed() is now true and the review must count.
    insert into public.customer_reviews (request_id, customer_id, craftsman_id, reviewer_id, score)
    values (v_request, v_customer, v_craftsman, v_owner, 9.0);

    select rating_count, rating_score into v_count, v_score
    from public.craftsmen where id = v_craftsman;

    if v_count <> 1 or v_score <> 2.0 then
        raise exception 'FAIL case 2: the revealed review was not counted (count=%, score=%)', v_count, v_score;
    end if;
    raise notice 'PASS case 2: the review counts once both sides reviewed';

    -- Case 3: the 7-day fallback. A review on a request completed long ago is
    -- revealed by time alone and must count.
    -- 015 made the window start at completed_at, which nothing rewrites, so that
    -- is the column to back-date. requests_updated_at would rewrite updated_at.
    alter table public.service_requests disable trigger requests_updated_at;
    update public.service_requests
       set updated_at = now() - interval '8 days',
           completed_at = now() - interval '8 days'
     where id = v_request2;
    alter table public.service_requests enable trigger requests_updated_at;
    insert into public.reviews (craftsman_id, reviewer_id, score_ten, comment, request_id)
    values (v_craftsman, v_customer, 6.0, 'revealed by time', v_request2);

    select rating_count, rating_score into v_count, v_score
    from public.craftsmen where id = v_craftsman;

    -- 024 counts customers, not rows: this is the same customer's second
    -- revealed verdict, so the count stays 1 and the score becomes the mean of
    -- his two verdicts (2.0 and 6.0 -> 4.0). The move from 2.0 to 4.0 is what
    -- proves the time-revealed row was counted.
    if v_count <> 1 or v_score <> 4.0 then
        raise exception 'FAIL case 3: a time-revealed review was not counted (count=%, score=%)', v_count, v_score;
    end if;
    raise notice 'PASS case 3: a review revealed by the 7-day rule counts';

    -- Case 4: the customer-side aggregate follows the same rule. After case 2
    -- both sides reviewed v_request, so that customer review is revealed and
    -- must be counted.
    if (select customer_rating_count from public.profiles where id = v_customer) <> 1 then
        raise exception 'FAIL case 4: the revealed customer review was not counted (count=%)',
            (select customer_rating_count from public.profiles where id = v_customer);
    end if;
    raise notice 'PASS case 4: the customer average follows the same reveal rule';

    -- Case 5: a customer review the other side has not answered stays hidden, so
    -- the profile aggregate must not move. This is the direction a craftsman can
    -- otherwise exploit to learn the score he received before he rates back.
    insert into public.service_requests
        (id, client_request_id, customer_id, craftsman_id, category_key, wilaya_code, commune, description, status)
    values
        (v_request3, gen_random_uuid(), v_customer, v_craftsman, 'plumbing', '16', 'Alger', 'fuite dans le garage', 'completed');

    insert into public.customer_reviews (request_id, customer_id, craftsman_id, reviewer_id, score)
    values (v_request3, v_customer, v_craftsman, v_owner, 3.0);

    if (select customer_rating_count from public.profiles where id = v_customer) <> 1 then
        raise exception 'FAIL case 5: a hidden customer review moved the customer average (count=%)',
            (select customer_rating_count from public.profiles where id = v_customer);
    end if;
    raise notice 'PASS case 5: a hidden customer review does not move the customer average';
end;
$$;

rollback;
