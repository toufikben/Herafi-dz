-- 032: operator-only manual placement sale (admin flavor).
--
-- The admin app needs one thing the approval RPC (030) does not offer: sell
-- a placement directly for a craftsman who paid outside Play (cash/manual),
-- without a pending request in between. Clients still cannot write
-- sponsored_listings (028 holds: no write policy, ever); this RPC is the
-- only new write path and it re-checks the operator email inside the
-- function, exactly like approve_ad_request.
--
-- The insert mirrors approve_ad_request: the 028 trigger closes an expired
-- same-tier slot first, and a still-live one surfaces as a duplicate-key
-- error the operator can act on. Window is the same 7 days.
--
-- Idempotent.

create or replace function public.admin_create_sponsored_listing(
    p_craftsman_id uuid,
    p_tier text
)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_craft public.craftsmen%rowtype;
    v_listing uuid;
begin
    if coalesce(auth.jwt() ->> 'email', '') <> 'www.toufik.bendjeddah@gmail.com' then
        raise exception 'not authorized';
    end if;

    if p_tier not in ('national', 'wilaya') then
        raise exception 'invalid tier';
    end if;

    select * into v_craft from public.craftsmen where id = p_craftsman_id;
    if not found then
        raise exception 'craftsman not found';
    end if;

    begin
        insert into public.sponsored_listings
            (craftsman_id, tier, wilaya_code, starts_at, ends_at, is_active, note)
        values
            (p_craftsman_id,
             p_tier,
             case when p_tier = 'wilaya' then v_craft.wilaya_code::text else null end,
             now(),
             now() + interval '7 days',
             true,
             'admin_manual')
        returning id into v_listing;
    exception when unique_violation then
        raise exception 'craftsman already has a live placement for this tier';
    end;

    return v_listing;
end;
$$;

revoke all on function public.admin_create_sponsored_listing(uuid, text) from public;
revoke all on function public.admin_create_sponsored_listing(uuid, text) from anon;
grant execute on function public.admin_create_sponsored_listing(uuid, text) to authenticated;
