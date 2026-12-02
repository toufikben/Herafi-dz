-- 014: a blind review must not move the published average before it is revealed.
--
-- 002's refresh_craftsman_rating() aggregated every verified review:
--
--     select round(avg(score_ten),1) from public.reviews
--     where craftsman_id = cid and is_verified
--
-- and craftsmen.rating_score / rating_count are readable by anyone. The moment
-- ONE side reviewed, the other side (and every visitor) could poll the craftsman
-- row, watch the count go up and the average shift, and recover the hidden
-- score as new_avg*new_count - old_avg*old_count. That defeats the blind window
-- that review_is_revealed() enforces on the review text.
--
-- The aggregate now follows the same rule as the text: a review counts only
-- once review_is_revealed() is true, i.e. both parties reviewed the request or
-- seven days passed since it was completed.
--
-- Time-based reveal has no write to trigger it, so a pg_cron job recomputes the
-- affected rows. Without it, a review revealed only by the 7-day rule would
-- never count.
--
-- Idempotent.

-- 1) Verified + revealed only.
create or replace function public.refresh_craftsman_rating(cid uuid)
returns void language plpgsql security definer set search_path = public as $$
begin
    update public.craftsmen set
        rating_score = coalesce((
            select round(avg(score_ten)::numeric, 1) from public.reviews
            where craftsman_id = cid
              and is_verified
              and public.review_is_revealed(request_id)
        ), 0),
        rating_count = (
            select count(*)::int from public.reviews
            where craftsman_id = cid
              and is_verified
              and public.review_is_revealed(request_id)
        )
    where id = cid;
end;
$$;

create or replace function public.refresh_customer_rating(cid uuid)
returns void language plpgsql security definer set search_path = public as $$
begin
    update public.profiles set
        customer_rating_score = coalesce((
            select round(avg(score)::numeric, 1) from public.customer_reviews
            where customer_id = cid
              and is_verified
              and public.review_is_revealed(request_id)
        ), 0),
        customer_rating_count = (
            select count(*)::int from public.customer_reviews
            where customer_id = cid
              and is_verified
              and public.review_is_revealed(request_id)
        )
    where id = cid;
end;
$$;

-- 2a) A customer review may reveal the craftsman review of the same request
-- (that is exactly what "both sides reviewed" means), so it must refresh the
-- craftsman aggregate too. Before 014 nothing did, and the craftsman average
-- stayed stale until an unrelated write touched the reviews table.
create or replace function public.on_customer_review_change()
returns trigger language plpgsql security definer set search_path = public as $$
begin
    if tg_op = 'delete' then
        perform public.refresh_customer_rating(old.customer_id);
        perform public.refresh_craftsman_rating(old.craftsman_id);
    else
        perform public.refresh_customer_rating(new.customer_id);
        perform public.refresh_craftsman_rating(new.craftsman_id);
    end if;
    return new;
end;
$$;

drop trigger if exists customer_reviews_rating_refresh on public.customer_reviews;
create trigger customer_reviews_rating_refresh
after insert or update or delete on public.customer_reviews
for each row execute function public.on_customer_review_change();

-- 2b) Recompute every row that may have become revealed by time.
create or replace function public.refresh_revealed_ratings()
returns integer language plpgsql security definer set search_path = public as $$
declare
    v_count integer := 0;
    r record;
begin
    for r in
        select distinct craftsman_id as id from public.reviews
        where is_verified and request_id is not null
    loop
        perform public.refresh_craftsman_rating(r.id);
        v_count := v_count + 1;
    end loop;

    for r in
        select distinct customer_id as id from public.customer_reviews
        where is_verified and request_id is not null
    loop
        perform public.refresh_customer_rating(r.id);
        v_count := v_count + 1;
    end loop;

    return v_count;
end;
$$;

revoke all on function public.refresh_revealed_ratings() from anon, authenticated;

-- 3) Run it on a schedule. `cron.schedule` with a name replaces an existing job.
create extension if not exists pg_cron;

do $$
begin
    perform cron.unschedule('herafi-reveal-ratings')
    where exists (select 1 from cron.job where jobname = 'herafi-reveal-ratings');
exception when others then
    null; -- unschedule raises when the job does not exist on some versions
end;
$$;

select cron.schedule(
    'herafi-reveal-ratings',
    '*/15 * * * *',
    $$select public.refresh_revealed_ratings();$$
);

-- 4) Recompute once now so any already-revealed row is correct after the change.
select public.refresh_revealed_ratings();
