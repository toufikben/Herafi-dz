-- Evidence for 022: a verdict is frozen the moment the other party can read it.
--
-- 004 gave UPDATE a 24-hour window and 021 gave DELETE the same window. Both
-- measure time only. That leaves the review itself editable exactly while it
-- matters: the blind window closes the instant the counterpart posts, and the
-- two writes can be seconds apart.
--
-- Reproduced against the live database:
--
--   RESULT 1 verdict visible to the craftsman before he reviews = 0
--   RESULT 2 verdict visible after he posts                    = 1   <- revealed
--   RESULT 3 he read it                                        = 2.0
--   RESULT 4 his own review withdrawn                          = 1
--   RESULT 5 verdict visible to him afterwards                  = 0
--
-- He read the verdict and left no verdict of his own: the blind window is
-- pointless if it can be opened, read and closed again. Inside the same 24
-- hours he can also simply rewrite his score after reading the counterpart's,
-- which is a worse version of the same hole.
--
-- So the rule is not about elapsed time alone: once the counterpart can read a
-- review, that review is on the record. Corrections stay possible while the
-- review is still blind, which is what "I judged too fast" actually means.
--
-- Rolled back at the end.

begin;

do $$
declare
    v_owner uuid := '11111111-1111-1111-1111-111111111111';
    v_cust  uuid := '33333333-3333-3333-3333-333333333333';
    v_craft uuid := '22222222-2222-2222-2222-222222222222';
    v_req   uuid := '99999999-9999-9999-9999-999999999999';  -- both parties review
    v_req2  uuid := '77777777-7777-7777-7777-777777777777';  -- stays blind
    v_vis   int;
    v_n     int;
    v_score numeric;
begin
    insert into auth.users (id, email, encrypted_password, email_confirmed_at,
                            created_at, updated_at, raw_app_meta_data, raw_user_meta_data,
                            aud, role, confirmation_token, recovery_token,
                            email_change_token_new, email_change)
    values (v_owner, 'frz1@herafi.test', 'x', now(), now(), now(), '{}',
            '{"user_type":"CRAFTSMAN"}', 'authenticated', 'authenticated', '', '', '', ''),
           (v_cust, 'frz2@herafi.test', 'x', now(), now(), now(), '{}',
            '{"user_type":"CLIENT"}', 'authenticated', 'authenticated', '', '', '', '');

    insert into public.craftsmen (id, owner_id, name, phone, category_key, wilaya_code, status)
    values (v_craft, v_owner, 'Freeze Craft', '0555500001', 'plumbing', '16', 'published');

    -- Both completed an hour ago: the seven-day fallback is not in play, so any
    -- reveal below is the mutual one.
    insert into public.service_requests
        (id, client_request_id, customer_id, craftsman_id, description, status,
         category_key, wilaya_code, completed_at)
    values (v_req,  v_req,  v_cust, v_craft, 'First job, both parties review it', 'completed',
            'plumbing', '16', now() - interval '1 hour'),
           (v_req2, v_req2, v_cust, v_craft, 'Second job, only the customer reviews', 'completed',
            'plumbing', '16', now() - interval '1 hour');

    -- 1) The customer posts. Nothing is revealed yet.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    insert into public.reviews (craftsman_id, reviewer_id, score_ten, comment, request_id)
    values (v_craft, v_cust, 2.0, 'terrible work', v_req);
    reset role;

    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_owner, 'role', 'authenticated')::text, true);
    select count(*) into v_vis from public.reviews where request_id = v_req;
    reset role;
    if v_vis <> 0 then
        raise exception 'FAIL setup: the verdict was revealed too early (% row(s))', v_vis;
    end if;
    raise notice 'PASS setup: the verdict is blind before the counterpart reviews';

    -- 2) The craftsman reviews the customer. Now both are revealed.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_owner, 'role', 'authenticated')::text, true);
    insert into public.customer_reviews (request_id, customer_id, craftsman_id, reviewer_id, score)
    values (v_req, v_cust, v_craft, v_owner, 3.0);

    select count(*) into v_vis from public.reviews where request_id = v_req;
    reset role;
    if v_vis <> 1 then
        raise exception 'FAIL setup: mutual reveal did not happen (% row(s))', v_vis;
    end if;
    raise notice 'PASS setup: the two verdicts are revealed together';

    -- 3) He has read 2.0. He must not be able to rewrite his own score now.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_owner, 'role', 'authenticated')::text, true);
    update public.customer_reviews set score = 9.0
     where reviewer_id = v_owner and request_id = v_req;
    get diagnostics v_n = row_count;
    reset role;
    if v_n <> 0 then
        raise exception 'FAIL case 1: the score was rewritten after reading the counterpart (% row(s))', v_n;
    end if;
    raise notice 'PASS case 1: a revealed review cannot be rewritten';

    -- 4) Nor can he delete it and walk away: that is the peek, closed again.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_owner, 'role', 'authenticated')::text, true);
    delete from public.customer_reviews where reviewer_id = v_owner and request_id = v_req;
    get diagnostics v_n = row_count;
    reset role;
    if v_n <> 0 then
        raise exception 'FAIL case 2: a revealed review was withdrawn (% row(s)); the peek stays open', v_n;
    end if;
    raise notice 'PASS case 2: a revealed review cannot be withdrawn';

    -- 5) The counterpart's verdict is therefore still the only truth on the row.
    perform set_config('request.jwt.claims', '', true);
    select score_ten into v_score from public.reviews
     where reviewer_id = v_cust and request_id = v_req;
    if v_score is distinct from 2.0 then
        raise exception 'FAIL case 3: the customer verdict changed to %', v_score;
    end if;
    raise notice 'PASS case 3: the verdict the craftsman read is still there';

    -- 6) The same freeze applies to the customer: no rewriting after reveal.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    update public.reviews set score_ten = 10.0
     where reviewer_id = v_cust and request_id = v_req;
    get diagnostics v_n = row_count;
    reset role;
    if v_n <> 0 then
        raise exception 'FAIL case 4: the customer rewrote a revealed review (% row(s))', v_n;
    end if;
    raise notice 'PASS case 4: the customer is frozen too';

    -- 7) A review that is still blind keeps the 24-hour correction window. The
    --    fix must not turn "I judged too fast" into a permanent record.
    set local role authenticated;
    perform set_config('request.jwt.claims',
                       json_build_object('sub', v_cust, 'role', 'authenticated')::text, true);
    insert into public.reviews (craftsman_id, reviewer_id, score_ten, comment, request_id)
    values (v_craft, v_cust, 4.0, 'first thoughts', v_req2);
    update public.reviews set score_ten = 7.0
     where reviewer_id = v_cust and request_id = v_req2;
    get diagnostics v_n = row_count;
    if v_n <> 1 then
        raise exception 'FAIL case 5: a still-blind review could not be corrected (% row(s))', v_n;
    end if;

    delete from public.reviews where reviewer_id = v_cust and request_id = v_req2;
    get diagnostics v_n = row_count;
    reset role;
    if v_n <> 1 then
        raise exception 'FAIL case 6: a still-blind review could not be withdrawn (% row(s))', v_n;
    end if;
    raise notice 'PASS case 5: a still-blind review can be corrected and withdrawn';

    raise notice 'SUMMARY all cases passed';
end $$;

rollback;
