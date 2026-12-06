-- 027: the repair sweep must reach accounts that no longer have a review.
--
-- refresh_revealed_ratings() is the function behind the `herafi-reveal-ratings`
-- cron job (*/15). It decided which accounts to recompute from the reviews
-- themselves:
--
--   select distinct craftsman_id from public.reviews
--    where is_verified and request_id is not null
--
-- so an account was visited only while it still carried a review. The moment
-- the last counting review was deleted — the 24-hour window in 021 allows it, an
-- account deletion cascades, or a row simply stopped passing review_is_revealed
-- — the id dropped out of that set and the stale average stayed on the profile
-- for good.
--
-- Reproduced against the live database before writing this:
--
--   RESULT customer c36cd0b4 holds customer_rating_score = 8.0
--          customer_rating_count = 1, with zero rows in customer_reviews
--   RESULT select refresh_customer_rating('c36cd0b4-...') resets it to 0 / 0
--
-- The repair was correct; nothing was asking it to run. A set of ids that can
-- only shrink is the wrong shape for a sweep, so this version walks the account
-- tables instead.
--
-- The blind rule from 014 is untouched: refresh_craftsman_rating() and
-- refresh_customer_rating() still gate every row on review_is_revealed(), and
-- both still count one opinion per reviewer (024). Only the list of accounts
-- being repaired changes.
--
-- Idempotent.

create or replace function public.refresh_revealed_ratings()
returns integer
language plpgsql
security definer
set search_path = 'public'
as $$
declare
    v_count integer := 0;
    r record;
begin
    -- Every craftsman row, whether or not a review survives. The aggregate is
    -- recomputed from scratch, so an account whose reviews are all gone comes
    -- back to 0 rather than keeping its last published number.
    for r in
        select c.id from public.craftsmen c
    loop
        perform public.refresh_craftsman_rating(r.id);
        v_count := v_count + 1;
    end loop;

    -- Only accounts that can be the subject of a customer review. A craftsman
    -- profile carries `customer_rating_*` columns too, but nothing writes a
    -- customer_reviews row against it, and rewriting those rows every quarter
    -- hour would be churn with no opinion behind it.
    for r in
        select p.id from public.profiles p where p.role = 'customer'
    loop
        perform public.refresh_customer_rating(r.id);
        v_count := v_count + 1;
    end loop;

    return v_count;
end;
$$;

-- It rewrites every aggregate in the schema. Only the scheduler and trusted
-- server code may call it: `anon` and `authenticated` never should.
revoke all on function public.refresh_revealed_ratings() from public;
revoke all on function public.refresh_revealed_ratings() from anon;
revoke all on function public.refresh_revealed_ratings() from authenticated;
grant execute on function public.refresh_revealed_ratings() to service_role;

-- Repair the drift that is already in the database: every account is now
-- visited, so one pass clears the scores that outlived their reviews.
select public.refresh_revealed_ratings();
