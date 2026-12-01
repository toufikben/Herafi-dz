-- P2 fix: the two parties of a request must be able to read each other's
-- profile row.
--
-- `profiles` only had "profiles are visible to their owner", so:
--   * a craftsman could not resolve the customer's display name for an incoming
--     request (the request list showed a raw uuid), and
--   * a customer could not read the craftsman's profile row at all.
-- Both calls returned 200 with an empty array, so the app failed silently.
--
-- A helper function is used instead of an inline EXISTS so the policy does not
-- re-enter the service_requests/craftsmen policies while it is evaluated.
-- Idempotent.

create or replace function public.shares_request_with(p_user uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select p_user is not null and exists (
        select 1
        from public.service_requests sr
        join public.craftsmen c on c.id = sr.craftsman_id
        where (sr.customer_id = auth.uid() and c.owner_id = p_user)
           or (sr.customer_id = p_user and c.owner_id = auth.uid())
    );
$$;

revoke all on function public.shares_request_with(uuid) from public;
grant execute on function public.shares_request_with(uuid) to authenticated;

drop policy if exists "profiles are visible to request counterparts" on public.profiles;
create policy "profiles are visible to request counterparts"
    on public.profiles for select to authenticated
    using (public.shares_request_with(profiles.id));
