-- Evidence for 019: the two fields a client could still move that decide what
-- other people see.
--
-- 1) completed_at is the blind-review clock (015). The guard stamped it only
--    when it was null, and the INSERT policy never constrained it, so a customer
--    could create a request with a pre-dated completed_at and complete it later:
--
--      insert ... status='open', completed_at = now() - interval '30 days'
--      -> after completion: completed_at is 30 days old
--      -> review_is_revealed() = true
--
--    The review then appears in the published average the moment it is written,
--    which is exactly what the blind window exists to prevent: the craftsman
--    reads a one-star review before writing his own, and can retaliate.
--
-- 2) image_urls was client-writable with any value. Object paths are
--    `{uploaderId}/{requestId}/{file}`, and the storage policy grants read
--    access by resolving the second folder to a request. A customer could point
--    his request at `{strangerId}/{strangerRequestId}/photo.jpg` and the
--    craftsman working his job would be handed a path the policy resolves
--    against someone else's request.
--
-- Rolled back at the end.

begin;

do $$
declare
    v_owner uuid := '11111111-1111-1111-1111-111111111111';
    v_cust  uuid := '33333333-3333-3333-3333-333333333333';
    v_craft uuid := '22222222-2222-2222-2222-222222222222';
    v_req   uuid := '88888888-8888-8888-8888-888888888888';
    v_other uuid := '77777777-7777-7777-7777-777777777777';
    v_ts    timestamptz;
    v_img   text;
    v_n     int;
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
    values (v_craft, v_owner, 'Craft One', '0555000001', 'plumbing', '16', 'published');

    -- 1) A customer may not pre-date the completion clock at creation.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    insert into public.service_requests
        (id, client_request_id, customer_id, craftsman_id, description, status,
         category_key, wilaya_code, completed_at)
    values (v_req, v_req, v_cust, v_craft, 'Fix the leaking kitchen sink', 'open',
            'plumbing', '16', now() - interval '30 days');
    reset role;

    select completed_at into v_ts from public.service_requests where id = v_req;
    if v_ts is not null then
        raise exception 'FAIL case 1: the client pre-dated completed_at at insert (%)', v_ts;
    end if;
    raise notice 'PASS case 1: completed_at cannot be pre-dated at creation';

    -- 2) The normal flow still stamps it, and only then.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_owner, 'role', 'authenticated')::text, true);
    update public.service_requests set status = 'in_progress' where id = v_req;
    reset role;

    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    update public.service_requests set status = 'completed' where id = v_req;
    reset role;

    select completed_at into v_ts from public.service_requests where id = v_req;
    if v_ts is null then
        raise exception 'FAIL case 2: completion did not stamp completed_at';
    end if;
    if v_ts < now() - interval '1 minute' then
        raise exception 'FAIL case 2: completion stamped a stale timestamp (%)', v_ts;
    end if;
    raise notice 'PASS case 2: completion stamps a fresh completed_at';

    -- 3) The blind window is therefore intact: a review written right now is not
    --    yet part of the published average.
    if public.review_is_revealed(v_req) then
        raise exception 'FAIL case 3: a freshly completed request is already revealed';
    end if;
    raise notice 'PASS case 3: a fresh completion keeps the blind window closed';

    -- 4) A customer cannot back-date completed_at on a live request either.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    update public.service_requests set completed_at = now() - interval '30 days'
     where id = v_req;
    reset role;
    select completed_at into v_ts from public.service_requests where id = v_req;
    if v_ts < now() - interval '1 minute' then
        raise exception 'FAIL case 4: the client rewrote completed_at to %', v_ts;
    end if;
    raise notice 'PASS case 4: completed_at cannot be back-dated after creation';

    -- 5) image_urls must stay inside the customer's own folder for this request.
    insert into public.service_requests
        (id, client_request_id, customer_id, craftsman_id, description, status,
         category_key, wilaya_code)
    values (v_other, v_other, v_cust, v_craft, 'Repaint the living room walls', 'open',
            'painting', '16');

    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    update public.service_requests
       set image_urls = array[v_cust::text || '/' || v_other::text || '/mine.jpg']
     where id = v_other;
    reset role;
    select image_urls[1] into v_img from public.service_requests where id = v_other;
    if v_img is null or v_img not like v_cust::text || '/' || v_other::text || '/%' then
        raise exception 'FAIL case 5: the customer could not attach his own photo (%)', v_img;
    end if;
    raise notice 'PASS case 5: a photo in the customer''s own chapter is accepted';

    -- 6) A photo pointing into someone else's folder is refused, not silently
    --    dropped: the two parties must never be handed a path that resolves
    --    against a different request.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    begin
        update public.service_requests
           set image_urls = array[v_cust::text || '/' || v_req::text || '/steal.jpg']
         where id = v_other;
        v_n := 1;
    exception when others then
        v_n := 0;
    end;
    reset role;
    select image_urls[1] into v_img from public.service_requests where id = v_other;
    if v_n = 1 or v_img not like v_cust::text || '/' || v_other::text || '/%' then
        raise exception 'FAIL case 6: a photo was attached through another request (%)', v_img;
    end if;
    raise notice 'PASS case 6: a photo cannot be attached through another request';

    -- 7) A foreign uploader folder is refused too.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    begin
        update public.service_requests
           set image_urls = array[v_owner::text || '/' || v_other::text || '/x.jpg']
         where id = v_other;
        v_n := 1;
    exception when others then
        v_n := 0;
    end;
    reset role;
    if v_n = 1 then
        raise exception 'FAIL case 7: a photo in a foreign folder was accepted';
    end if;
    raise notice 'PASS case 7: a photo in a foreign folder is refused';

    -- 7b) A bare relative filename is not an object path and is left alone: the
    --     retry pass stores exactly that when a pick produced no folder yet.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    update public.service_requests set image_urls = array['photo.jpg'] where id = v_other;
    reset role;
    if (select image_urls[1] from public.service_requests where id = v_other) <> 'photo.jpg' then
        raise exception 'FAIL case 7b: a bare filename was refused';
    end if;
    raise notice 'PASS case 7b: a bare filename is not treated as an object path';

    -- 7c) The list is bounded.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    begin
        update public.service_requests
           set image_urls = (
               select array_agg(v_cust::text || '/' || v_other::text || '/' || g || '.jpg')
               from generate_series(1, 40) g
           )
         where id = v_other;
        v_n := 1;
    exception when others then
        v_n := 0;
    end;
    reset role;
    if v_n = 1 then
        raise exception 'FAIL case 7c: an unbounded photo list was accepted';
    end if;
    raise notice 'PASS case 7c: the photo list is bounded';

    -- 8) An http(s) link and a local file path are still accepted: the app stores
    --    a local path for a photo whose upload failed and retries it later, and
    --    legacy rows carry full URLs.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    update public.service_requests
       set image_urls = array['C:\cache\herafi-photo-pending\a.jpg',
                              'https://example.supabase.co/storage/v1/object/authenticated/x.jpg']
     where id = v_other;
    reset role;
    if (select array_length(image_urls, 1) from public.service_requests where id = v_other) <> 2 then
        raise exception 'FAIL case 8: a local retry path and a legacy URL were dropped';
    end if;
    raise notice 'PASS case 8: local retry paths and legacy URLs are kept';

    raise notice 'SUMMARY all cases passed';
end;
$$;

rollback;
