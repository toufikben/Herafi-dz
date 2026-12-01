-- P2: allow the customer to confirm completion, and auto-complete after 7 days.
-- The v1.2.0 guard allowed only the assigned craftsman to change status, which
-- made customer-side confirmation impossible. This narrows it: the customer may
-- make exactly one transition, in_progress -> completed, and nothing else.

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
        return new;
    end if;

    if v_is_customer then
        if new.craftsman_id is distinct from old.craftsman_id then
            raise exception 'customer may not change craftsman_id';
        end if;
        -- The single transition a customer is allowed to make.
        if new.status is distinct from old.status
           and not (old.status = 'in_progress' and new.status = 'completed') then
            raise exception 'customer may only confirm completion of work in progress';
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

-- Auto-complete: a request that has been in progress for 7 days is completed by
-- the server so both parties can review. Exposed as a function so it can be
-- called by pg_cron or by an Edge Function on a schedule.
create or replace function public.auto_complete_stale_requests()
returns integer
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_count integer;
begin
    with updated as (
        update public.service_requests
        set status = 'completed'
        where status = 'in_progress'
          and updated_at < now() - interval '7 days'
        returning 1
    )
    select count(*)::int into v_count from updated;
    return v_count;
end;
$$;

revoke all on function public.auto_complete_stale_requests() from anon, authenticated;

-- Try to schedule it when pg_cron is available. Failure is non-fatal: the
-- function can also be invoked from an Edge Function or a manual admin call.
do $$
begin
    if exists (select 1 from pg_extension where extname = 'pg_cron') then
        perform cron.unschedule('herafi-auto-complete')
            where exists (select 1 from cron.job where jobname = 'herafi-auto-complete');
        perform cron.schedule(
            'herafi-auto-complete',
            '0 3 * * *',
            'select public.auto_complete_stale_requests();'
        );
        raise notice 'pg_cron job herafi-auto-complete scheduled';
    else
        raise notice 'pg_cron not installed; call auto_complete_stale_requests() from a scheduler';
    end if;
end $$;
