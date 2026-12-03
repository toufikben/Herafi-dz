-- 023: the 7-day auto-complete fallback must measure the job, not the last write.
--
-- 015 dated the fallback off `service_requests.updated_at`:
--
--   update public.service_requests
--      set status = 'completed'
--    where status = 'in_progress'
--      and updated_at < now() - interval '7 days'
--
-- and `set_updated_at()` rewrites that column on ANY update. Reproduced against
-- the live database:
--
--   SETUP craftsman write touched 1 row(s)
--   RESULT A row is now 0.00 days old by updated_at (was 10)
--   RESULT B requests completed by the fallback = 0
--   RESULT C status after the fallback = in_progress
--
-- The craftsman re-saves the job with the same status and ten days of waiting
-- disappear. Repeated every few days, the job never completes, never becomes
-- reviewable, and the customer is locked in: 008 lets only the customer confirm
-- completion, and the owner can keep the row in `in_progress` indefinitely.
--
-- The clock has to be a moment the parties cannot move, so it is a new column
-- stamped once by the server and restored from OLD on any client write — the
-- same ownership model as `completed_at` (019). Legacy rows fall back to
-- `updated_at`, which is the best approximation available for them.
--
-- Idempotent.

alter table public.service_requests
    add column if not exists in_progress_at timestamptz;

-- Legacy rows that are still running: the last write is the only evidence of
-- when the work started, and it is what the old code measured anyway.
update public.service_requests
   set in_progress_at = updated_at
 where status = 'in_progress'
   and in_progress_at is null;

-- The server owns the clock: stamped when the row enters `in_progress`, frozen
-- afterwards. A client write never moves it.
create or replace function public.set_request_in_progress_at()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    -- Trusted server code (fallback job, data repair) may date the row.
    if auth.uid() is null or pg_trigger_depth() > 1 then
        if new.status = 'in_progress' and new.in_progress_at is null then
            new.in_progress_at := now();
        end if;
        if new.status not in ('in_progress', 'completed') then
            new.in_progress_at := null;
        end if;
        return new;
    end if;

    -- A client never owns the clock. Whatever it sent is discarded.
    if tg_op = 'INSERT' then
        new.in_progress_at := case when new.status = 'in_progress' then now() else null end;
        return new;
    end if;

    if old.in_progress_at is not null then
        new.in_progress_at := old.in_progress_at;
    elsif new.status = 'in_progress' and old.status is distinct from 'in_progress' then
        new.in_progress_at := now();
    else
        new.in_progress_at := null;
    end if;

    -- A job that leaves the working state loses its start clock; a cancelled job
    -- that is reopened starts a fresh one.
    if new.status not in ('in_progress', 'completed') then
        new.in_progress_at := null;
    end if;

    return new;
end;
$$;

drop trigger if exists requests_in_progress_at on public.service_requests;
create trigger requests_in_progress_at
    before insert or update on public.service_requests
    for each row execute function public.set_request_in_progress_at();

-- The fallback now measures the job, not the last write.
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
          -- The start of the work, not the last time anyone touched the row.
          -- Legacy rows carry updated_at as their approximation.
          and coalesce(in_progress_at, updated_at) < now() - interval '7 days'
        returning 1
    )
    select count(*)::int into v_count from updated;
    return v_count;
end;
$$;

revoke all on function public.auto_complete_stale_requests() from anon, authenticated;
