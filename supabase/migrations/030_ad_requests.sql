-- 030: ad requests — one-tap request from the craftsman's own profile,
-- approved by the operator from the sponsored tab.
--
-- Flow: the owner opens his own listing, taps "Request an ad for this shop",
-- picks national/wilaya, done. The server already has everything the
-- placement needs (the card draws name/phone/wilaya from the craftsman row),
-- so a request carries only craftsman_id + tier. Nothing about the listing
-- can be forged: RLS lets a craftsman insert a request for his OWN row and
-- nothing else, and approval happens in a security-definer RPC that checks
-- the caller's email against the operator allowlist before it may write a
-- sponsored_listings row. Clients still cannot write listings directly
-- (028 holds: no write policy there, ever).
--
-- One pending request per craftsman per tier: a second tap while one is
-- waiting is a duplicate the UI can explain, not a second row to triage.
--
-- Idempotent.

create table if not exists public.ad_requests (
    id uuid primary key default gen_random_uuid(),
    craftsman_id uuid not null references public.craftsmen(id) on delete cascade,
    tier text not null
        check (tier in ('national', 'wilaya')),
    status text not null default 'pending'
        check (status in ('pending', 'approved', 'rejected')),
    -- The placement this request became, once approved. Kept for audit and
    -- so a re-delivered approval cannot create a second listing.
    listing_id uuid references public.sponsored_listings (id) on delete set null,
    requested_at timestamptz not null default now(),
    decided_at timestamptz,
    decided_by uuid,
    created_at timestamptz not null default now()
);

create unique index if not exists ad_requests_one_pending_per_tier_idx
    on public.ad_requests (craftsman_id, tier)
    where status = 'pending';

create index if not exists ad_requests_craftsman_idx
    on public.ad_requests (craftsman_id);

create index if not exists ad_requests_status_idx
    on public.ad_requests (status, requested_at);

alter table public.ad_requests enable row level security;

-- Insert: only for your own craftsman row. The craftsman_id in the payload
-- is not trusted; the policy resolves it against the caller's owned profile.
drop policy if exists "craftsmen insert own ad requests" on public.ad_requests;
create policy "craftsmen insert own ad requests"
    on public.ad_requests for insert to authenticated
    with check (exists (
        select 1 from public.craftsmen c
        where c.id = craftsman_id and c.owner_id = auth.uid()
    ));

-- Read: your own requests, or the operator's queue (all of it).
drop policy if exists "own or operator read ad requests" on public.ad_requests;
create policy "own or operator read ad requests"
    on public.ad_requests for select to authenticated
    using (
        exists (
            select 1 from public.craftsmen c
            where c.id = craftsman_id and c.owner_id = auth.uid()
        )
        or coalesce(auth.jwt() ->> 'email', '') = 'www.toufik.bendjeddah@gmail.com'
    );

-- No update/delete policy exists, on purpose: decisions go through the RPCs
-- below, which re-check the operator email inside the function. A client
-- that tries PostgREST update gets nothing.
revoke all on public.ad_requests from anon, authenticated;
grant select, insert on public.ad_requests to authenticated;

-- Approve: pending -> live placement. The window is the same 7 days the
-- manual sales and the Play boosts use. The listing insert goes through the
-- 028 trigger, so an expired same-tier slot is closed first and a still-live
-- one surfaces as a duplicate-key error the operator can act on.
create or replace function public.approve_ad_request(p_request_id uuid)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_req public.ad_requests%rowtype;
    v_craft public.craftsmen%rowtype;
    v_listing uuid;
begin
    if coalesce(auth.jwt() ->> 'email', '') <> 'www.toufik.bendjeddah@gmail.com' then
        raise exception 'not authorized';
    end if;

    select * into v_req
      from public.ad_requests
     where id = p_request_id
       for update;

    if not found then
        raise exception 'request not found';
    end if;
    if v_req.status <> 'pending' then
        raise exception 'request already decided';
    end if;

    select * into v_craft from public.craftsmen where id = v_req.craftsman_id;
    if not found then
        raise exception 'craftsman not found';
    end if;

    begin
        insert into public.sponsored_listings
            (craftsman_id, tier, wilaya_code, starts_at, ends_at, is_active, note)
        values
            (v_req.craftsman_id,
             v_req.tier,
             case when v_req.tier = 'wilaya' then v_craft.wilaya_code::text else null end,
             now(),
             now() + interval '7 days',
             true,
             'ad_request:' || v_req.id::text)
        returning id into v_listing;
    exception when unique_violation then
        raise exception 'craftsman already has a live placement for this tier';
    end;

    update public.ad_requests
       set status = 'approved',
           decided_at = now(),
           decided_by = auth.uid(),
           listing_id = v_listing
     where id = v_req.id;

    return v_listing;
end;
$$;

revoke all on function public.approve_ad_request(uuid) from public;
revoke all on function public.approve_ad_request(uuid) from anon;
grant execute on function public.approve_ad_request(uuid) to authenticated;

create or replace function public.reject_ad_request(p_request_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_req public.ad_requests%rowtype;
begin
    if coalesce(auth.jwt() ->> 'email', '') <> 'www.toufik.bendjeddah@gmail.com' then
        raise exception 'not authorized';
    end if;

    select * into v_req
      from public.ad_requests
     where id = p_request_id
       for update;

    if not found then
        raise exception 'request not found';
    end if;
    if v_req.status <> 'pending' then
        raise exception 'request already decided';
    end if;

    update public.ad_requests
       set status = 'rejected',
           decided_at = now(),
           decided_by = auth.uid()
     where id = v_req.id;
end;
$$;

revoke all on function public.reject_ad_request(uuid) from public;
revoke all on function public.reject_ad_request(uuid) from anon;
grant execute on function public.reject_ad_request(uuid) to authenticated;
