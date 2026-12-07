-- 028: sponsored placements — the fourth tab.
--
-- The page sells rank, not trust. A craftsman buys reach for a window of time:
--
--   national  -> shown to the whole country, above the wilaya rows
--   wilaya    -> shown only to his own wilaya
--
-- Everything here follows from that one sentence. The client may read the table
-- and nothing else, so a craftsman can never publish an advertisement he did not
-- pay for; the window is the contract, so an ended placement disappears without
-- an operator remembering to switch it off; and the table carries no
-- verification column, because a paid slot must never buy the badge (that stays
-- `craftsmen.is_verified`, which only the server sets).
--
-- Idempotent.

create table if not exists public.sponsored_listings (
    id uuid primary key default gen_random_uuid(),
    craftsman_id uuid not null references public.craftsmen(id) on delete cascade,
    tier text not null,
    -- Null for a national row: it is shown everywhere, so pinning it to one
    -- wilaya would exclude it from the country view and include it nowhere.
    wilaya_code text,
    starts_at timestamptz not null default now(),
    ends_at timestamptz not null,
    -- The operator's switch. It never opens the slot on its own: the select
    -- policy below reads the window regardless.
    is_active boolean not null default true,
    -- What the buyer was charged, kept for the invoice, never shown in the app.
    note text,
    created_at timestamptz not null default now(),
    constraint sponsored_listings_tier_check check (tier in ('national', 'wilaya')),
    constraint sponsored_listings_window_check check (ends_at > starts_at),
    -- A national row carries no wilaya; a wilaya row must carry one.
    constraint sponsored_listings_tier_wilaya_check check (
        (tier = 'national' and wilaya_code is null)
        or (tier = 'wilaya' and wilaya_code is not null)
    )
);

-- The page asks: live rows, national first, then my wilaya, newest first.
create index if not exists sponsored_listings_placement_idx
    on public.sponsored_listings (tier, wilaya_code, ends_at desc);

-- One live placement per craftsman per tier: a buyer cannot stack two national
-- slots and fill the page with his own name.
--
-- The predicate is `is_active` rather than the window, because a partial index
-- cannot call now() (not immutable). That leaves one gap, closed by the trigger
-- below: a row whose window has ended keeps is_active until the hourly closer
-- runs, and would block selling the same craftsman a new slot of that tier.
create unique index if not exists sponsored_listings_one_live_per_tier_idx
    on public.sponsored_listings (craftsman_id, tier)
    where is_active;

create index if not exists sponsored_listings_craftsman_idx
    on public.sponsored_listings (craftsman_id);

/**
 * A placement is active only while it is inside its window.
 *
 * Two things have to be true when a row lands, and neither can be expressed in
 * the unique index (a partial index cannot call now(), which is not immutable):
 *
 *  - a slot whose paid time is already over must not be written as active, or it
 *    would occupy the unique slot and block the next renewal with a
 *    duplicate-key error that reads like a bug;
 *  - inserting a new slot closes whatever same-tier slot already ran out, so a
 *    renewal does not collide with the row it replaces.
 *
 * An overlapping live row is NOT closed: two paid slots at once is a real
 * conflict someone should see, and silently cancelling a placement a customer
 * paid for is worse than an error.
 */
create or replace function public.sponsored_listing_replace_expired()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    update public.sponsored_listings
       set is_active = false
     where craftsman_id = new.craftsman_id
       and tier = new.tier
       and is_active
       and ends_at <= now();

    if new.ends_at <= now() then
        new.is_active := false;
    end if;

    return new;
end;
$$;

drop trigger if exists sponsored_listings_replace_expired on public.sponsored_listings;
create trigger sponsored_listings_replace_expired
    before insert on public.sponsored_listings
    for each row execute function public.sponsored_listing_replace_expired();

alter table public.sponsored_listings enable row level security;

-- Read only, live only. The time test is inside the policy rather than left to
-- the client: an expired row must be invisible to every device at once, not
-- after the next app update.
drop policy if exists "sponsored listings are publicly readable while live" on public.sponsored_listings;
create policy "sponsored listings are publicly readable while live"
    on public.sponsored_listings
    for select
    to anon, authenticated
    using (
        is_active
        and now() between starts_at and ends_at
    );

-- No insert, update or delete policy exists, on purpose. Postgres denies a write
-- to a table with RLS enabled and no matching policy, so selling a placement is
-- a service-role operation only (SQL editor, admin panel, payment webhook).
revoke all on public.sponsored_listings from anon, authenticated;
grant select on public.sponsored_listings to anon, authenticated;

-- The window is the contract, but `is_active` should agree with it so the admin
-- view does not show a live switch on a dead placement.
create or replace function public.close_expired_sponsored_listings()
returns integer
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_count integer;
begin
    with closed as (
        update public.sponsored_listings
           set is_active = false
         where is_active
           and ends_at <= now()
        returning 1
    )
    select count(*)::int into v_count from closed;
    return v_count;
end;
$$;

revoke all on function public.close_expired_sponsored_listings() from public;
revoke all on function public.close_expired_sponsored_listings() from anon, authenticated;
grant execute on function public.close_expired_sponsored_listings() to service_role;

create extension if not exists pg_cron;

do $$
begin
    perform cron.unschedule('herafi-close-sponsored')
    where exists (select 1 from cron.job where jobname = 'herafi-close-sponsored');
exception when others then
    null; -- unschedule raises when the job does not exist on some versions
end;
$$;

select cron.schedule(
    'herafi-close-sponsored',
    '7 * * * *',
    $$select public.close_expired_sponsored_listings();$$
);
