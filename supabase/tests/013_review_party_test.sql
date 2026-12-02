-- Evidence for 013: a review must belong to the parties of the request it cites.
--
-- Before 013 the guard only checked that the reviewer was one of the request
-- parties. A customer could post a review naming ANY craftsman id, so a review
-- for a job done by craftsman A could be attributed to craftsman B and change
-- B's published rating. Symmetrically, a craftsman could rate an unrelated
-- customer.
--
-- Every case runs inside a transaction that is rolled back.

begin;

do $$
declare
    v_customer uuid := gen_random_uuid();
    v_owner uuid := gen_random_uuid();
    v_other uuid := gen_random_uuid();
    v_craftsman uuid := gen_random_uuid();
    v_other_craftsman uuid := gen_random_uuid();
    v_request uuid := gen_random_uuid();
    v_request2 uuid := gen_random_uuid();
    v_request3 uuid := gen_random_uuid();
    v_ok boolean;
begin
    insert into auth.users (instance_id, id, aud, role, email, encrypted_password,
        email_confirmed_at, created_at, updated_at, raw_app_meta_data, raw_user_meta_data,
        confirmation_token, recovery_token, email_change_token_new, email_change,
        email_change_token_current, reauthentication_token)
    values
        ('00000000-0000-0000-0000-000000000000', v_customer, 'authenticated', 'authenticated',
         'g-customer@herafi-sql-test.com', crypt('TestPass!2026', gen_salt('bf')),
         now(), now(), now(), '{"provider":"email","providers":["email"]}',
         jsonb_build_object('full_name', 'Guard Customer', 'user_type', 'customer'),
         '', '', '', '', '', ''),
        ('00000000-0000-0000-0000-000000000000', v_owner, 'authenticated', 'authenticated',
         'g-owner@herafi-sql-test.com', crypt('TestPass!2026', gen_salt('bf')),
         now(), now(), now(), '{"provider":"email","providers":["email"]}',
         jsonb_build_object('full_name', 'Guard Owner', 'user_type', 'craftsman'),
         '', '', '', '', '', ''),
        ('00000000-0000-0000-0000-000000000000', v_other, 'authenticated', 'authenticated',
         'g-other@herafi-sql-test.com', crypt('TestPass!2026', gen_salt('bf')),
         now(), now(), now(), '{"provider":"email","providers":["email"]}',
         jsonb_build_object('full_name', 'Guard Other', 'user_type', 'craftsman'),
         '', '', '', '', '', '');

    insert into public.craftsmen (id, owner_id, name, category_key, wilaya_code, commune, phone, description)
    values
        (v_craftsman, v_owner, 'Guard Craftsman', 'plumbing', '16', 'Alger', '0550000001', ''),
        (v_other_craftsman, v_other, 'Other Craftsman', 'plumbing', '16', 'Alger', '0550000002', '');

    -- One request per case so a unique violation can never be mistaken for the
    -- guard rejecting the row.
    insert into public.service_requests
        (id, client_request_id, customer_id, craftsman_id, category_key, wilaya_code, commune, description, status)
    values
        (v_request, gen_random_uuid(), v_customer, v_craftsman, 'plumbing', '16', 'Alger', 'fuite dans la cuisine', 'completed'),
        (v_request2, gen_random_uuid(), v_customer, v_craftsman, 'plumbing', '16', 'Alger', 'fuite dans la salle de bain', 'completed'),
        (v_request3, gen_random_uuid(), v_customer, v_craftsman, 'plumbing', '16', 'Alger', 'fuite dans le couloir', 'completed');

    -- Case 1: the real party rates the real craftsman -> accepted and verified.
    insert into public.reviews (craftsman_id, reviewer_id, score_ten, comment, request_id)
    values (v_craftsman, v_customer, 9.0, 'ok', v_request);
    raise notice 'PASS case 1: the request customer may rate the request craftsman';

    -- Case 2: the same customer cannot attribute the review to a craftsman who
    -- never did the job.
    v_ok := false;
    begin
        insert into public.reviews (craftsman_id, reviewer_id, score_ten, comment, request_id)
        values (v_other_craftsman, v_customer, 1.0, 'misattributed', v_request2);
        v_ok := true;
    exception when others then
        null;
    end;
    if v_ok then
        raise exception 'FAIL case 2: a review was attributed to a craftsman outside the request';
    end if;
    raise notice 'PASS case 2: a review cannot name a craftsman outside the request';

    -- Case 3: a craftsman cannot rate a customer who is not the request customer.
    v_ok := false;
    begin
        insert into public.customer_reviews (request_id, customer_id, craftsman_id, reviewer_id, score)
        values (v_request3, v_other, v_craftsman, v_owner, 1.0);
        v_ok := true;
    exception when others then
        null;
    end;
    if v_ok then
        raise exception 'FAIL case 3: a customer review was attributed to a customer outside the request';
    end if;
    raise notice 'PASS case 3: a customer review cannot name a customer outside the request';

    -- Case 4: the honest reverse direction still works.
    insert into public.customer_reviews (request_id, customer_id, craftsman_id, reviewer_id, score)
    values (v_request3, v_customer, v_craftsman, v_owner, 8.0);
    raise notice 'PASS case 4: the request craftsman may rate the request customer';

    -- Case 5: the rejected rows never touched the unrelated craftsman's rating.
    if (select rating_count from public.craftsmen where id = v_other_craftsman) <> 0 then
        raise exception 'FAIL case 5: a rejected review still changed the other craftsman rating';
    end if;
    raise notice 'PASS case 5: the unrelated craftsman keeps a zero rating';
end;
$$;

rollback;
