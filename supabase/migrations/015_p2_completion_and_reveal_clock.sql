-- 015: the completion fallback must run, and the reveal clock must not restart.
--
-- Two defects, both in the P2 review flow.
--
-- 1. 003 defined auto_complete_stale_requests() and tried to schedule it, but at
--    the moment it ran pg_cron was not installed. The `do` block took its else
--    branch, printed a notice, and exited. pg_cron was installed later, by 014.
--    Nothing ever rescheduled the job, so the fallback that moves a request stuck
--    in progress to 'completed' — the only way many requests ever become
--    reviewable — had never executed once.
--
-- 2. review_is_revealed() measured the 7-day blind window from
--    service_requests.updated_at, and set_updated_at() rewrites that column on
--    ANY update. Adding a photo, correcting the commune, any later write reset
--    the clock, so a review could stay hidden indefinitely while the other party
--    waited for it to appear. The window has to start at a moment that never
--    moves: the completion time.
--
-- Idempotent.

-- 1) A completion timestamp that nothing rewrites.
alter table public.service_requests
    add column if not exists completed_at timestamptz;

-- Legacy rows: the best available approximation of when they were completed.
update public.service_requests
   set completed_at = updated_at
 where status = 'completed'
   and completed_at is null;

create or replace function public.set_request_completed_at()
returns trigger language plpgsql as $$
begin
    -- Stamped once, when the request first becomes completed, and then frozen.
    -- An explicit value (data repair, the auto-complete job dating the row) wins.
    if new.status = 'completed'
       and new.completed_at is null
       and (old.status is distinct from 'completed' or old.completed_at is null) then
        new.completed_at := now();
    end if;
    return new;
end;
$$;

drop trigger if exists requests_completed_at on public.service_requests;
create trigger requests_completed_at
before insert or update on public.service_requests
for each row execute function public.set_request_completed_at();

-- 2) The reveal window starts at completion, not at the last write.
create or replace function public.review_is_revealed(p_request_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select
        p_request_id is null
        or exists (
            select 1 from public.reviews r
            join public.customer_reviews cr on cr.request_id = r.request_id
            where r.request_id = p_request_id
        )
        or exists (
            select 1 from public.service_requests sr
            where sr.id = p_request_id
              and sr.status = 'completed'
              -- completed_at is frozen after completion; updated_at is only a
              -- fallback for rows written before this migration.
              and coalesce(sr.completed_at, sr.updated_at) < now() - interval '7 days'
        );
$$;

-- 3) Schedule the fallback for real. pg_cron is installed now, but the scheduling
--    is written so that a missing extension cannot silently succeed: it raises.
create extension if not exists pg_cron;

do $$
begin
    if not exists (select 1 from pg_extension where extname = 'pg_cron') then
        raise exception 'pg_cron is required: without it the 7-day completion fallback never runs';
    end if;

    perform cron.unschedule('herafi-auto-complete')
        where exists (select 1 from cron.job where jobname = 'herafi-auto-complete');

    perform cron.schedule(
        'herafi-auto-complete',
        '0 3 * * *',
        'select public.auto_complete_stale_requests();'
    );
    raise notice 'pg_cron job herafi-auto-complete scheduled';
end;
$$;

-- 4) The auto-complete job must also date the rows it completes, otherwise the
--    reveal window starts at the job run instead of at completion. It already
--    goes through the trigger above; this keeps the intent explicit.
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
