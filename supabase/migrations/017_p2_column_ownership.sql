-- 017: the database owns the columns that decide trust, and visitors own nothing.
--
-- Auditing the live project showed that a signed-in user could write the very
-- columns the product relies on to be honest. Each one was reproduced:
--
--   1. `anon` could TRUNCATE every table. Anyone with the published anon key
--      (it ships inside the APK) could wipe the whole database. RLS does not
--      apply to TRUNCATE, so a policy cannot stop it — only the grant can.
--
--   2. A craftsman could grant himself the verified badge:
--        update craftsmen set is_verified=true, rating_score=10.0 ...
--      The whole point of `is_verified` is that the server grants it.
--
--   3. A user could promote himself to admin and invent a customer rating:
--        update profiles set role='admin', customer_rating_score=10.0 ...
--
--   4. A customer could backdate `completed_at`, which the blind-review window
--      is measured from, and read the other party's review immediately:
--        update service_requests set completed_at = now() - interval '30 days'
--
--   5. A reviewer could move `created_at` into the future and keep the 24-hour
--      edit window open forever.
--
--   6. A reviewer could flip `is_verified`, and `anon` could call the scheduled
--      maintenance jobs.
--
-- The fix is in two layers:
--   * grants — revoke what no client role needs, above all TRUNCATE;
--   * triggers — server-owned columns are restored from OLD on every write, so
--     a client that sends them simply has the value ignored instead of the whole
--     request failing.
--
-- Legitimate writes (name, phone, description, availability, comment, profile
-- name, a review inside 24h) still work; case 7 of the test proves it.
--
-- Idempotent.

-- ---------------------------------------------------------------------------
-- 1) Grants. TRUNCATE, REFERENCES and TRIGGER are not subject to RLS and no
--    client needs them.
-- ---------------------------------------------------------------------------
do $$
declare
    t text;
begin
    for t in
        select tablename from pg_tables where schemaname = 'public'
    loop
        execute format('revoke truncate, references, trigger on public.%I from anon, authenticated', t);
        execute format('revoke all on public.%I from anon', t);
    end loop;
end $$;

-- Anonymous visitors may still read the public facing catalogue: a craftsman
-- listing and a revealed review are meant to be seen without an account.
grant select on public.craftsmen to anon;
grant select on public.reviews to anon;

-- The maintenance jobs are scheduled by pg_cron as the owner. A visitor has no
-- business running them, and `refresh_revealed_ratings` in particular recomputes
-- every published average.
revoke execute on function public.auto_complete_stale_requests() from public, anon, authenticated;
revoke execute on function public.refresh_revealed_ratings() from public, anon, authenticated;
revoke execute on function public.refresh_craftsman_rating(uuid) from public, anon, authenticated;
revoke execute on function public.refresh_customer_rating(uuid) from public, anon, authenticated;
revoke execute on function public.shares_request_with(uuid) from anon;

-- ---------------------------------------------------------------------------
-- 2) craftsmen: the verified badge, the rating and the owner belong to the
--    server. A suspended listing cannot be republished by its owner.
-- ---------------------------------------------------------------------------
create or replace function public.craftsmen_server_guard()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    -- Server-side code (cron, service role) may write anything.
    -- `pg_trigger_depth() > 1` means this UPDATE was issued by one of our own
    -- triggers — refresh_craftsman_rating runs from on_review_change — and the
    -- client's JWT is still in the session there, so `auth.uid()` alone cannot
    -- tell a client write from a trusted internal one.
    if auth.uid() is null or pg_trigger_depth() > 1 then
        return new;
    end if;

    if tg_op = 'INSERT' then
        new.is_verified := false;
        new.rating_score := 0;
        new.rating_count := 0;
        if new.status not in ('pending', 'published') then
            new.status := 'pending';
        end if;
        return new;
    end if;

    -- Ownership never moves, and the badge and average are never client-set.
    new.owner_id := old.owner_id;
    new.is_verified := old.is_verified;
    new.rating_score := old.rating_score;
    new.rating_count := old.rating_count;

    -- A suspension is a moderation decision, not a listing state.
    if old.status = 'suspended' then
        new.status := 'suspended';
    elsif new.status not in ('pending', 'published') then
        new.status := old.status;
    end if;

    return new;
end;
$$;

drop trigger if exists craftsmen_server_guard on public.craftsmen;
create trigger craftsmen_server_guard
    before insert or update on public.craftsmen
    for each row execute function public.craftsmen_server_guard();

-- ---------------------------------------------------------------------------
-- 3) profiles: the role is decided at signup, and the customer rating is
--    computed from reviews, never asserted by the user.
-- ---------------------------------------------------------------------------
create or replace function public.profiles_server_guard()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_meta_role text;
begin
    if auth.uid() is null or pg_trigger_depth() > 1 then
        return new;
    end if;

    if tg_op = 'INSERT' then
        -- Derive the role from the account metadata written at signup; a body
        -- claiming 'admin' is simply ignored.
        select case
                   when lower(coalesce(raw_user_meta_data ->> 'user_type', 'CLIENT')) = 'craftsman'
                   then 'craftsman' else 'customer'
               end
          into v_meta_role
          from auth.users where id = new.id;
        new.role := coalesce(v_meta_role, 'customer');
        new.customer_rating_score := 0;
        new.customer_rating_count := 0;
        return new;
    end if;

    new.id := old.id;
    new.role := old.role;
    new.customer_rating_score := old.customer_rating_score;
    new.customer_rating_count := old.customer_rating_count;
    return new;
end;
$$;

drop trigger if exists profiles_server_guard on public.profiles;
create trigger profiles_server_guard
    before insert or update on public.profiles
    for each row execute function public.profiles_server_guard();

-- ---------------------------------------------------------------------------
-- 4) reviews / customer_reviews: the edit clock starts server-side, the
--    verification flag is never client-owned, and a review cannot be moved to
--    another request, craftsman or reviewer to escape its history.
--    The reviewer's display name comes from the profile so it cannot be spoofed.
-- ---------------------------------------------------------------------------
create or replace function public.reviews_server_guard()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_name text;
begin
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

drop trigger if exists reviews_server_guard on public.reviews;
create trigger reviews_server_guard
    before insert or update on public.reviews
    for each row execute function public.reviews_server_guard();

drop trigger if exists customer_reviews_server_guard on public.customer_reviews;
create trigger customer_reviews_server_guard
    before insert or update on public.customer_reviews
    for each row execute function public.reviews_server_guard();

-- ---------------------------------------------------------------------------
-- 5) service_requests: completed_at is the anchor of the blind-review window
--    and must not be rewritable once set.
--    Trigger names sort alphabetically, so `requests_completed_at` has already
--    stamped the value by the time this runs.
-- ---------------------------------------------------------------------------
create or replace function public.service_requests_server_guard()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    if auth.uid() is null then
        return new;
    end if;

    if old.completed_at is not null then
        new.completed_at := old.completed_at;
    end if;

    return new;
end;
$$;

drop trigger if exists requests_server_guard on public.service_requests;
create trigger requests_server_guard
    before update on public.service_requests
    for each row execute function public.service_requests_server_guard();
