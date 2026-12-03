-- Evidence for 018: the evidence behind a rating must stop moving once the job
-- is closed.
--
-- 017 stopped a client from writing the columns that decide trust. It did not
-- stop a party from rewriting the job itself after the fact, which was
-- reproduced:
--
--   ALLOWED | customer rewrites description of a COMPLETED request
--   ALLOWED | craftsman rewrites description of a COMPLETED request
--   ALLOWED | customer overwrites image_urls of a COMPLETED request
--
-- That matters because the review hangs off the request: the reviewer explains
-- a score by pointing at a description and photos, and either party can replace
-- both afterwards. A craftsman who got two stars can turn "fix the leaking
-- kitchen sink" into something he can plausibly answer for, so the rating looks
-- unfair to every later reader.
--
-- Rolled back at the end.

begin;

do $$
declare
    v_owner uuid := '11111111-1111-1111-1111-111111111111';
    v_cust  uuid := '33333333-3333-3333-3333-333333333333';
    v_craft uuid := '22222222-2222-2222-2222-222222222222';
    v_done  uuid := '55555555-5555-5555-5555-555555555555';
    v_live  uuid := '66666666-6666-6666-6666-666666666666';
    v_desc  text;
    v_img   text;
    v_ok    boolean;
begin
    insert into auth.users (id, email, encrypted_password, email_confirmed_at,
                            created_at, updated_at, raw_app_meta_data, raw_user_meta_data,
                            aud, role, confirmation_token, recovery_token,
                            email_change_token_new, email_change)
    values (v_owner, 'owner@herafi.test', 'x', now(), now(), now(), '{}',
            '{"user_type":"CRAFTSMAN"}', 'authenticated', 'authenticated', '', '', '', ''),
           (v_cust, 'cust@herafi.test', 'x', now(), now(), now(), '{}',
            '{"user_type":"CLIENT"}', 'authenticated', 'authenticated', '', '', '', '');

    insert into public.craftsmen (id, owner_id, name, phone, category_key, wilaya_code, status)
    values (v_craft, v_owner, 'Craft Name', '0555000001', 'plumbing', '16', 'published');

    insert into public.service_requests (id, customer_id, craftsman_id, description, status,
                                         category_key, wilaya_code, commune, image_urls, completed_at)
    values (v_done, v_cust, v_craft, 'Fix the leaking kitchen sink please', 'completed',
            'plumbing', '16', 'Bab Ezzouar', array['u/r/a.jpg'], now()),
           (v_live, v_cust, v_craft, 'Repaint the living room walls please', 'in_progress',
            'painting', '16', 'Bab Ezzouar', array['u/r/b.jpg'], null);

    -- 1) The customer cannot rewrite the description of a closed job.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    update public.service_requests set description = 'I never agreed to that'
     where id = v_done;
    reset role;
    select description into v_desc from public.service_requests where id = v_done;
    if v_desc <> 'Fix the leaking kitchen sink please' then
        raise exception 'FAIL case 1: the customer rewrote a completed job description';
    end if;
    raise notice 'PASS case 1: a closed job description is immutable for the customer';

    -- 2) Nor can the craftsman.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_owner, 'role', 'authenticated')::text, true);
    update public.service_requests set description = 'customer refused to pay'
     where id = v_done;
    reset role;
    select description into v_desc from public.service_requests where id = v_done;
    if v_desc <> 'Fix the leaking kitchen sink please' then
        raise exception 'FAIL case 2: the craftsman rewrote a completed job description';
    end if;
    raise notice 'PASS case 2: a closed job description is immutable for the craftsman';

    -- 3) Nor the photos, which are the other half of the evidence.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    update public.service_requests set image_urls = array['x/y/z.jpg'] where id = v_done;
    reset role;
    select image_urls::text into v_img from public.service_requests where id = v_done;
    if v_img <> '{u/r/a.jpg}' then
        raise exception 'FAIL case 3: the photos of a completed job were replaced (%)', v_img;
    end if;
    raise notice 'PASS case 3: a closed job keeps its photos';

    -- 4) The closed job cannot be reopened or cancelled by either party.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    update public.service_requests set status = 'cancelled' where id = v_done;
    reset role;
    if (select status from public.service_requests where id = v_done) <> 'completed' then
        raise exception 'FAIL case 4: a completed job was moved out of completed';
    end if;
    raise notice 'PASS case 4: a closed job cannot change state again';

    -- 5) The location of a closed job is frozen too: changing the wilaya would
    --    move the job to a different market in every regional listing.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    update public.service_requests set wilaya_code = '31', commune = 'Oran'
     where id = v_done;
    reset role;
    if (select wilaya_code from public.service_requests where id = v_done) <> '16' then
        raise exception 'FAIL case 5: a completed job was moved to another wilaya';
    end if;
    raise notice 'PASS case 5: a closed job stays in its wilaya';

    -- 6) An in-progress job is still editable: the parties agree the details
    --    while the work is happening, and blocking that would break the flow.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    update public.service_requests set description = 'Repaint the living room and hallway'
     where id = v_live;
    reset role;
    select description into v_desc from public.service_requests where id = v_live;
    if v_desc <> 'Repaint the living room and hallway' then
        raise exception 'FAIL case 6: an in-progress job can no longer be clarified';
    end if;
    raise notice 'PASS case 6: a live job is still editable';

    -- 7) The parties can still confirm completion: the customer's own
    --    in_progress -> completed transition must keep working.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    v_ok := false;
    begin
        update public.service_requests set status = 'completed' where id = v_live;
        v_ok := true;
    exception when others then
        v_ok := false;
    end;
    reset role;
    if not v_ok then
        raise exception 'FAIL case 7: the customer can no longer confirm completion';
    end if;
    if (select status from public.service_requests where id = v_live) <> 'completed' then
        raise exception 'FAIL case 7: completion did not stick';
    end if;
    if (select completed_at from public.service_requests where id = v_live) is null then
        raise exception 'FAIL case 7: completed_at was not stamped';
    end if;
    raise notice 'PASS case 7: completion still works and stamps completed_at';

    raise notice 'SUMMARY all cases passed';
end;
$$;

rollback;
