-- Evidence for 021: deleting a review is not a way around the 24-hour window.
--
-- 004 limited UPDATE to `created_at > now() - interval '24 hours'`, so a verdict
-- became frozen one day after it was written:
--
--   update reviews set score_ten = 1.0 where ...   -- 0 rows once the window closed
--
-- but the DELETE policy was left wide open:
--
--   create policy "users can delete their own review" on public.reviews
--       for delete to authenticated using (reviewer_id = auth.uid());
--
-- so the same reviewer could delete the frozen row and insert a fresh one. The
-- insert is stamped with `now()` by 020, which opens a brand-new 24-hour window
-- and, because the rating trigger recomputes on delete and again on insert,
-- moves the craftsman's published average in between. The other party had
-- already read the verdict; nothing told them it changed.
--
-- A deletion is therefore allowed only inside the same window as an edit, which
-- is what a "take it back, I got it wrong" withdrawal actually is.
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
    v_n     int;
    v_score numeric;
    v_rating numeric;
begin
    insert into auth.users (id, email, encrypted_password, email_confirmed_at,
                            created_at, updated_at, raw_app_meta_data, raw_user_meta_data,
                            aud, role, confirmation_token, recovery_token,
                            email_change_token_new, email_change)
    values (v_owner, 'del1@herafi.test', 'x', now(), now(), now(), '{}',
            '{"user_type":"CRAFTSMAN"}', 'authenticated', 'authenticated', '', '', '', ''),
           (v_cust, 'del2@herafi.test', 'x', now(), now(), now(), '{}',
            '{"user_type":"CLIENT"}', 'authenticated', 'authenticated', '', '', '', '');

    insert into public.craftsmen (id, owner_id, name, phone, category_key, wilaya_code, status)
    values (v_craft, v_owner, 'Delete Guard Craft', '0555200001', 'plumbing', '16', 'published');

    insert into public.service_requests
        (id, client_request_id, customer_id, craftsman_id, description, status,
         category_key, wilaya_code, completed_at)
    values (v_req,  v_req,  v_cust, v_craft, 'First job, reviewed long ago', 'completed',
            'plumbing', '16', now() - interval '30 days'),
           (v_req2, v_req2, v_cust, v_craft, 'Second job, reviewed while still blind', 'completed',
            'plumbing', '16', now() - interval '1 hour');

    -- 1) A review written 30 days ago, i.e. far outside the edit window.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    insert into public.reviews (craftsman_id, reviewer_id, score_ten, comment, request_id)
    values (v_craft, v_cust, 9.0, 'the verdict the craftsman read', v_req);
    reset role;

    -- Trusted code ages it; a client cannot write created_at (020).
    perform set_config('request.jwt.claims', '', true);
    update public.reviews set created_at = now() - interval '30 days'
     where reviewer_id = v_cust and request_id = v_req;

    -- The window is closed for edits: prove the premise before testing deletes.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    update public.reviews set score_ten = 1.0
     where reviewer_id = v_cust and request_id = v_req;
    get diagnostics v_n = row_count;
    reset role;
    if v_n <> 0 then
        raise exception 'FAIL setup: the 24h edit window did not close (% row(s) updated)', v_n;
    end if;
    raise notice 'PASS setup: an old review cannot be edited';

    -- 2) Deleting it must be refused as well, otherwise delete + reinsert is an
    --    edit that ignores the window.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    delete from public.reviews where reviewer_id = v_cust and request_id = v_req;
    get diagnostics v_n = row_count;
    reset role;
    if v_n <> 0 then
        raise exception 'FAIL case 1: an old review was deleted (% row(s)); delete + reinsert bypasses the 24h window', v_n;
    end if;
    raise notice 'PASS case 1: an old review cannot be deleted';

    -- 3) Therefore the frozen verdict is still the one on the row.
    perform set_config('request.jwt.claims', '', true);
    select score_ten into v_score from public.reviews
     where reviewer_id = v_cust and request_id = v_req;
    if v_score is distinct from 9.0 then
        raise exception 'FAIL case 2: the verdict changed to % without an in-window write', v_score;
    end if;
    raise notice 'PASS case 2: the frozen verdict survives';

    -- 4) And the published average still reflects it: delete + reinsert would
    --    have moved the craftsman's rating.
    select rating_score into v_rating from public.craftsmen where id = v_craft;
    if v_rating is distinct from 9.0 then
        raise exception 'FAIL case 3: the published rating moved to % (%)', v_rating, v_craft;
    end if;
    raise notice 'PASS case 3: the published rating did not move';

    -- 5) A fresh review can still be withdrawn: "I judged too fast" is a
    --    legitimate 24-hour action, and the fix must not remove it.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    insert into public.reviews (craftsman_id, reviewer_id, score_ten, comment, request_id)
    values (v_craft, v_cust, 4.0, 'second thoughts', v_req2);
    delete from public.reviews where reviewer_id = v_cust and request_id = v_req2;
    get diagnostics v_n = row_count;
    reset role;
    if v_n <> 1 then
        raise exception 'FAIL case 4: a fresh review could not be withdrawn (% row(s) deleted)', v_n;
    end if;
    raise notice 'PASS case 4: a fresh review can still be withdrawn';

    -- 6) customer_reviews shares the guard and the hole.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_owner, 'role', 'authenticated')::text, true);
    insert into public.customer_reviews (request_id, customer_id, craftsman_id, reviewer_id, score)
    values (v_req, v_cust, v_craft, v_owner, 3.0);
    reset role;

    perform set_config('request.jwt.claims', '', true);
    update public.customer_reviews set created_at = now() - interval '30 days'
     where reviewer_id = v_owner and request_id = v_req;

    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_owner, 'role', 'authenticated')::text, true);
    delete from public.customer_reviews where reviewer_id = v_owner and request_id = v_req;
    get diagnostics v_n = row_count;
    reset role;
    if v_n <> 0 then
        raise exception 'FAIL case 5: an old customer review was deleted (% row(s))', v_n;
    end if;
    raise notice 'PASS case 5: an old customer review cannot be deleted';

    raise notice 'SUMMARY all cases passed';
end $$;

rollback;
