-- P2/P3-06: only the customer confirms completion.
--
-- 003_p2_completion.sql restricted the customer to in_progress -> completed, but
-- the craftsman branch of the same trigger returned early, so the assigned
-- craftsman could PATCH a request straight to 'completed'. Completion is the
-- customer's confirmation (with the 7-day auto-complete job as the fallback), so
-- the craftsman branch has to allow only the work transitions.
--
-- Allowed:
--   craftsman: -> accepted, in_progress, cancelled   (never 'completed')
--   customer : open -> cancelled, in_progress -> completed
--   no JWT   : trusted server-side code (the auto-complete job)
-- Idempotent.

create or replace function public.service_requests_immutable_guard()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_is_owner boolean;
    v_is_customer boolean;
begin
    if new.customer_id is distinct from old.customer_id then
        raise exception 'customer_id cannot be changed';
    end if;

    select exists (
        select 1 from public.craftsmen c
        where c.id = old.craftsman_id and c.owner_id = auth.uid()
    ) into v_is_owner;
    v_is_customer := (old.customer_id = auth.uid());

    if v_is_owner then
        if new.craftsman_id is distinct from old.craftsman_id then
            raise exception 'assigned craftsman may not change craftsman_id';
        end if;
        -- The craftsman works the job but cannot declare it finished: that is
        -- the customer's confirmation, or the 7-day fallback. 'quoted' stays
        -- allowed until P3-04 removes the status from the schema.
        if new.status is distinct from old.status
           and new.status not in ('quoted', 'accepted', 'in_progress', 'cancelled') then
            raise exception 'only the customer can confirm completion';
        end if;
        return new;
    end if;

    if v_is_customer then
        if new.craftsman_id is distinct from old.craftsman_id then
            raise exception 'customer may not change craftsman_id';
        end if;
        -- The two transitions a customer is allowed to make.
        if new.status is distinct from old.status
           and not (
               (old.status = 'in_progress' and new.status = 'completed')
               or (old.status = 'open' and new.status = 'cancelled')
           ) then
            raise exception 'customer may only confirm completion of work in progress or cancel before it starts';
        end if;
        return new;
    end if;

    -- No authenticated party (service role / scheduled job): allow, the caller
    -- is trusted server-side code.
    if auth.uid() is null then
        return new;
    end if;
    raise exception 'only request parties may update a request';
end;
$$;

drop trigger if exists service_requests_immutable_guard on public.service_requests;
create trigger service_requests_immutable_guard
    before update on public.service_requests
    for each row execute function public.service_requests_immutable_guard();
