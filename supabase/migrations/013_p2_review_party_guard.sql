-- 013: a review must belong to the parties of the request it cites.
--
-- 002's review_request_guard() only checked that the REVIEWER was one of the
-- request parties:
--
--     if v_customer is distinct from new.reviewer_id
--        and v_owner is distinct from new.reviewer_id then raise ...
--
-- It never compared new.craftsman_id with the request's craftsman_id, and never
-- compared new.customer_id with the request's customer_id. The consequences:
--
--   * a customer could post a review for a job done by craftsman A while naming
--     craftsman B, and the rating trigger would recompute B's published
--     average from that row (rating manipulation between competing craftsmen);
--   * a craftsman could rate any customer id, including one who never hired
--     them, and move that profile's customer_rating_score.
--
-- The guard now pins both directions to the request. Legacy rows
-- (request_id IS NULL) keep their old behaviour: they stay unverified and are
-- not attributed to a request. Idempotent.

create or replace function public.review_request_guard()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_status text;
    v_customer uuid;
    v_craftsman uuid;
    v_owner uuid;
begin
    if new.request_id is null then
        -- Legacy import path: legacy rows stay unverified.
        new.is_verified := false;
        return new;
    end if;

    select status, customer_id, craftsman_id into v_status, v_customer, v_craftsman
    from public.service_requests where id = new.request_id;
    if not found then
        raise exception 'review request does not exist';
    end if;
    if v_status <> 'completed' then
        raise exception 'reviews require a completed request';
    end if;

    -- The reviewed craftsman must be the one who took the job.
    if v_craftsman is distinct from new.craftsman_id then
        raise exception 'review craftsman is not the craftsman of the request';
    end if;

    select c.owner_id into v_owner
    from public.craftsmen c where c.id = v_craftsman;

    if v_customer is distinct from new.reviewer_id
       and v_owner is distinct from new.reviewer_id then
        raise exception 'only request parties may review';
    end if;

    -- customer_reviews carries the reviewed customer explicitly; when present it
    -- must be the customer of the request. Kept in its own block (not folded
    -- into the condition above) because public.reviews has no customer_id
    -- column and plpgsql does not guarantee short-circuit evaluation.
    if tg_table_name = 'customer_reviews' then
        if v_customer is distinct from new.customer_id then
            raise exception 'reviewed customer is not the customer of the request';
        end if;
    end if;

    new.is_verified := true;
    return new;
end;
$$;

drop trigger if exists reviews_request_guard on public.reviews;
create trigger reviews_request_guard
before insert or update on public.reviews
for each row execute function public.review_request_guard();

drop trigger if exists customer_reviews_request_guard on public.customer_reviews;
create trigger customer_reviews_request_guard
before insert or update on public.customer_reviews
for each row execute function public.review_request_guard();
