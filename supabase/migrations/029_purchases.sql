-- 029: purchases & subscriptions (Play Billing entitlements).
--
-- Two tables, one rule: the client may READ its owner's rows and may never
-- write either table. Money facts are written exclusively by the
-- `verify-play-purchase` Edge Function with the service role, after the
-- token has been verified against the Play Developer API. A crafted client
-- therefore cannot grant itself Pro, extend a window, or re-open a refunded
-- purchase.
--
--   purchases      one row per verified Play purchase token. The token is
--                  unique, so a re-delivered purchase (retries, RTDN, a
--                  double tap on "subscribe") converges to the same row.
--   subscriptions  one row per craftsman, the current state of their plan.
--                  Read by the app to draw the Pro section in Settings and by
--                  `craftsman_has_pro(...)` before unlocking Pro behaviour.
--
-- Neither table carries a verification flag a client could flip: the
-- `verified_at` / status columns are set only when the Play Developer API
-- confirms the transaction.
--
-- Idempotent.

create table if not exists public.purchases (
    id uuid primary key default gen_random_uuid(),
    craftsman_id uuid not null references public.craftsmen(id) on delete cascade,
    -- Play product id, e.g. 'pro_monthly', 'pro_annual', 'boost_wilaya'.
    product_id text not null,
    purchase_token text not null,
    order_id text,
    -- Raw Play response kept for audits and dispute handling. Never rendered.
    payload jsonb not null default '{}'::jsonb,
    status text not null default 'active'
        check (status in ('active', 'canceled', 'expired', 'refunded')),
    acknowledged_at timestamptz,
    -- Set once the entitlement this purchase pays for has been granted
    -- (subscription upsert / boost sponsored listing). Guards double-grants
    -- on RTDN redeliveries.
    granted_at timestamptz,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    constraint purchases_purchase_token_key unique (purchase_token)
);

create index if not exists purchases_craftsman_idx on public.purchases (craftsman_id);

-- Boosts (boost_wilaya / boost_national) grant a sponsored listing. The link
-- lets a refund arriving over RTDN kill exactly the placement it paid for.
alter table public.sponsored_listings
    add column if not exists purchase_id uuid references public.purchases (id) on delete set null;

create index if not exists sponsored_listings_purchase_idx
    on public.sponsored_listings (purchase_id) where purchase_id is not null;

create table if not exists public.subscriptions (
    id uuid primary key default gen_random_uuid(),
    -- One open subscription row per craftsman: subscribing again replaces the
    -- state of the same row instead of stacking rows.
    craftsman_id uuid not null unique references public.craftsmen(id) on delete cascade,
    product_id text not null,
    status text not null default 'active'
        check (status in ('active', 'canceled', 'in_grace_period', 'on_hold', 'paused', 'expired')),
    started_at timestamptz not null default now(),
    expires_at timestamptz,
    auto_renew boolean not null default true,
    store_token text,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

create index if not exists subscriptions_expiry_idx on public.subscriptions (expires_at);

alter table public.purchases enable row level security;
alter table public.subscriptions enable row level security;

-- Read your own rows only. No insert/update/delete policy exists, on purpose:
-- with RLS enabled, a table without a matching policy refuses the write.
drop policy if exists "craftsmen read own purchases" on public.purchases;
create policy "craftsmen read own purchases"
    on public.purchases for select to authenticated
    using (exists (
        select 1 from public.craftsmen c
        where c.id = craftsman_id and c.owner_id = auth.uid()
    ));

drop policy if exists "craftsmen read own subscription" on public.subscriptions;
create policy "craftsmen read own subscription"
    on public.subscriptions for select to authenticated
    using (exists (
        select 1 from public.craftsmen c
        where c.id = craftsman_id and c.owner_id = auth.uid()
    ));

-- The 006 default-privileges grant would otherwise hand authenticated SELECT,
-- INSERT, UPDATE and DELETE on tables created by postgres. Tighten to read.
revoke all on public.purchases from anon, authenticated;
revoke all on public.subscriptions from anon, authenticated;
grant select on public.purchases to authenticated;
grant select on public.subscriptions to authenticated;

-- Entitlement check for server-side callers (Edge Functions, future RPCs).
-- 'canceled' keeps entitlement until expiry, matching Play semantics; a paused
-- or on-hold subscription does not grant Pro.
create or replace function public.craftsman_has_pro(p_craftsman_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select exists (
        select 1 from public.subscriptions s
        where s.craftsman_id = p_craftsman_id
          and s.status in ('active', 'in_grace_period', 'canceled')
          and s.expires_at is not null
          and s.expires_at > now()
    );
$$;

revoke all on function public.craftsman_has_pro(uuid) from public;
revoke all on function public.craftsman_has_pro(uuid) from anon, authenticated;
grant execute on function public.craftsman_has_pro(uuid) to service_role;

-- Hourly sweeper: flips lapsed subscriptions so every reader agrees the plan
-- ended, instead of relying on clients checking expiry locally.
create or replace function public.close_expired_subscriptions()
returns integer
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_count integer;
begin
    with closed as (
        update public.subscriptions
           set status = 'expired', updated_at = now()
         where status <> 'expired'
           and expires_at is not null
           and expires_at <= now()
        returning 1
    )
    select count(*)::int into v_count from closed;
    return v_count;
end;
$$;

revoke all on function public.close_expired_subscriptions() from public;
revoke all on function public.close_expired_subscriptions() from anon, authenticated;
grant execute on function public.close_expired_subscriptions() to service_role;

create extension if not exists pg_cron;

do $$
begin
    perform cron.unschedule('herafi-close-subscriptions')
    where exists (select 1 from cron.job where jobname = 'herafi-close-subscriptions');
exception when others then
    null;
end;
$$;

select cron.schedule(
    'herafi-close-subscriptions',
    '13 * * * *',
    $$select public.close_expired_subscriptions();$$
);
