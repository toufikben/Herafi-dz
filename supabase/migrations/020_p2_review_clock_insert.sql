-- 020: the review edit clock is server-owned at INSERT too.
--
-- 017 froze `created_at` on UPDATE — "the 24-hour edit window is measured from
-- created_at, so both must be untouchable after the row exists" — but left the
-- column entirely client-supplied on INSERT. A reviewer could write:
--
--   insert into reviews (..., created_at = now() + interval '10 years')
--
-- which was accepted, and then:
--
--   now() - created_at < interval '24 hours'  ->  true for the next ten years
--
-- The 24-hour edit window therefore never closed: a review could be rewritten at
-- will long after the other party had read it, and because every list orders by
-- `created_at desc`, it also sat on top of the craftsman's profile permanently.
-- The same hole existed on `customer_reviews`, which shares this guard.
--
-- The rule applied here is the one the other trust columns already follow: on
-- INSERT a client gets the server clock; on UPDATE the original value is restored
-- (017); trusted server code, which runs with no JWT, keeps an explicit value so
-- backfills and imports still work.
--
-- This replaces `reviews_server_guard` wholesale rather than adding a second
-- trigger, so the two rules cannot drift apart. Idempotent.

create or replace function public.reviews_server_guard()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_name text;
begin
    -- Server-side code (cron, backfill, service role) may write anything.
    if auth.uid() is null then
        return new;
    end if;

    if tg_op = 'INSERT' then
        -- Only `reviews` stores a denormalised reviewer name; `customer_reviews`
        -- has no such column and touching it would abort the insert.
        if tg_table_name = 'reviews' then
            select nullif(btrim(p.display_name), '') into v_name
              from public.profiles p where p.id = new.reviewer_id;
            if v_name is not null then
                new.reviewer_name := left(v_name, 80);
            end if;
        end if;

        -- The edit window is measured from this value, and the published order
        -- is `created_at desc`. A client-supplied clock is therefore either a
        -- way to keep editing forever (future) or to bury a verdict under newer
        -- reviews (past). Neither is allowed.
        new.created_at := now();
        return new;
    end if;

    -- Immutable identity and timing on update. `review_is_revealed` reads the
    -- request, and the 24-hour edit window is measured from created_at, so both
    -- must be untouchable after the row exists.
    new.created_at := old.created_at;
    new.is_verified := old.is_verified;
    new.reviewer_id := old.reviewer_id;
    new.request_id := old.request_id;
    new.craftsman_id := old.craftsman_id;
    if tg_table_name = 'customer_reviews' then
        new.customer_id := old.customer_id;
    end if;
    return new;
end;
$$;

-- The trigger definitions are unchanged and already point at this function;
-- restated so a fresh database that applies 020 without 017 still gets them.
drop trigger if exists reviews_server_guard on public.reviews;
create trigger reviews_server_guard
    before insert or update on public.reviews
    for each row execute function public.reviews_server_guard();

drop trigger if exists customer_reviews_server_guard on public.customer_reviews;
create trigger customer_reviews_server_guard
    before insert or update on public.customer_reviews
    for each row execute function public.reviews_server_guard();
