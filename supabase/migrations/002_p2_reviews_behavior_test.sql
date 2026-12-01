-- P2 behavior proof (run against herafi-dz, 2026-11-30).
-- Prereq users: p2customer@test.local / p2craftsman@test.local created via auth.users.
-- Verifies: open-request review blocked; completed-request reviews aggregated
-- for both craftsman and customer.
do $$
declare
  v_cust uuid := 'bca5b4de-d7a3-4353-8313-7b2d20865de6';
  v_owner uuid := '14c9de08-3c6d-4b3c-93a2-62f978ff1d92';
  v_craft uuid;
  v_req uuid;
  v_open_blocked boolean := false;
  v_score numeric;
begin
  delete from public.customer_reviews where customer_id=v_cust;
  delete from public.reviews where reviewer_id=v_cust;
  delete from public.service_requests where customer_id=v_cust;
  delete from public.craftsmen where owner_id=v_owner;

  insert into public.craftsmen (id,owner_id,name,category_key,wilaya_code,phone,status)
    values (gen_random_uuid(), v_owner, 'P2 Behavior Craftsman', 'test', '16', '0555000000', 'published')
    returning id into v_craft;

  insert into public.service_requests (id,customer_id,craftsman_id,category_key,wilaya_code,description,status)
    values (gen_random_uuid(), v_cust, v_craft, 'test', '16', 'P2 behavior test request', 'open')
    returning id into v_req;

  begin
    insert into public.reviews (id,craftsman_id,reviewer_id,score_ten,comment,request_id)
      values (gen_random_uuid(), v_craft, v_cust, 9.0, 'should be blocked', v_req);
  exception when others then
    v_open_blocked := true;
  end;
  if not v_open_blocked then
    raise exception 'FAIL P2-04: review on OPEN request was allowed';
  end if;

  perform set_config('request.jwt.claim.sub', v_owner::text, true);
  update public.service_requests set status='completed' where id=v_req;
  perform set_config('request.jwt.claim.sub', '', true);

  insert into public.reviews (id,craftsman_id,reviewer_id,score_ten,comment,request_id)
    values (gen_random_uuid(), v_craft, v_cust, 8.0, 'verified review', v_req);
  select rating_score into v_score from public.craftsmen where id=v_craft;
  if v_score is distinct from 8.0 then
    raise exception 'FAIL P2-10: verified rating not aggregated, got %', v_score;
  end if;

  insert into public.customer_reviews (id,request_id,customer_id,craftsman_id,reviewer_id,score)
    values (gen_random_uuid(), v_req, v_cust, v_craft, v_owner, 7.0);
  if not exists (select 1 from public.profiles where id=v_cust and customer_rating_score=7.0 and customer_rating_count=1) then
    raise exception 'FAIL P2-06: customer rating not aggregated';
  end if;

  raise notice 'PASS behavior: open blocked, verified reviews aggregated both ways';
end $$;

-- Result 2026-11-30: query returned 201 [] (no exception).
-- Verified rows: craftsmen.rating_score=8.0/count=1, reviews.is_verified=true,
-- customer_reviews.score=7.0/is_verified=true, profiles.customer_rating_score=7.0/count=1.
