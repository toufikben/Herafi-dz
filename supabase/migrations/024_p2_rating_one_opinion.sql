-- 024: one customer is one opinion.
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
-- Ten tiny jobs, each reviewed 10.0, and the published average reads 10.0 while
-- exactly one person ever judged him. The lever works in reverse too: one
-- hostile customer can bury a good craftsman.
--
-- The published average is a statement about customers, so it counts customers.
-- Each reviewer contributes one value — the mean of his revealed verdicts on this
-- craftsman — and the published average is the mean of those per-customer
-- values. `rating_count` becomes the number of customers, which is what the
-- number next to the stars has always claimed to mean.
--
-- `review_is_revealed` still gates every row, so the blind rule from 014 is
-- unchanged: a verdict only counts once the curtain is open.
--
-- Idempotent.

create or replace function public.refresh_craftsman_rating(cid uuid)
returns void
language plpgsql
security definer
set search_path = 'public'
as $$
begin
    update public.craftsmen set
        rating_score = coalesce((
            -- One row per customer: the mean of that customer's revealed
            -- verdicts, then the mean across customers. A customer who reviewed
            -- five times does not speak five times.
            select round(avg(per_customer)::numeric, 1) from (
                select avg(score_ten)::numeric as per_customer
                  from public.reviews
                 where craftsman_id = cid
                   and is_verified
                   and public.review_is_revealed(request_id)
                 group by reviewer_id
            ) opinions
        ), 0),
        rating_count = (
            select count(distinct reviewer_id)::int from public.reviews
             where craftsman_id = cid
               and is_verified
               and public.review_is_revealed(request_id)
        )
    where id = cid;
end;
$$;

create or replace function public.refresh_customer_rating(cid uuid)
returns void
language plpgsql
security definer
set search_path = 'public'
as $$
begin
    update public.profiles set
        customer_rating_score = coalesce((
            select round(avg(per_reviewer)::numeric, 1) from (
                select avg(score)::numeric as per_reviewer
                  from public.customer_reviews
                 where customer_id = cid
                   and is_verified
                   and public.review_is_revealed(request_id)
                 group by reviewer_id
            ) opinions
        ), 0),
        customer_rating_count = (
            select count(distinct reviewer_id)::int from public.customer_reviews
             where customer_id = cid
               and is_verified
               and public.review_is_revealed(request_id)
        )
    where id = cid;
end;
$$;

-- Bring every existing aggregate in line with the new definition.
select public.refresh_craftsman_rating(id) from public.craftsmen;
select public.refresh_customer_rating(id) from public.profiles;
