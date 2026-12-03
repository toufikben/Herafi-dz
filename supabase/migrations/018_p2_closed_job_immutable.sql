-- 018: a closed job stops moving, so the evidence behind a rating is stable.
--
-- 017 closed the columns that decide *trust* (badge, average, role, the blind
-- review clock). It left the job itself writable after completion, which was
-- reproduced:
--
--   ALLOWED | customer rewrites description of a COMPLETED request
--   ALLOWED | craftsman rewrites description of a COMPLETED request
--   ALLOWED | customer overwrites image_urls of a COMPLETED request
--
-- The review hangs off that row: the reviewer explains a score by pointing at a
-- description and photos. If either party can replace both afterwards, a
-- craftsman who got two stars can turn "fix the leaking kitchen sink" into a
-- job he can plausibly answer for, and the rating then looks unfair to everyone
-- who reads it later. The same applies to the customer: a craftsman who was
-- paid late can rewrite the scope to make the customer look unreasonable.
--
-- A job is "closed" once it is `completed` or `cancelled`. From that point the
-- descriptive fields and the location are frozen in the guard. Status is frozen
-- too: a completed job cannot be cancelled or reopened, which is what would let
-- the rating be detached from the work it describes.
--
-- Deliberately still writable after close:
--   * nothing the client needs for the normal flow — completion is the last step;
--   * server-side code (cron, service role) bypasses the guard, so the 7-day
--     auto-complete and data repair keep working.
--
-- Idempotent.

create or replace function public.service_requests_evidence_guard()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    -- Scheduled jobs and trusted server code run with no JWT.
    if auth.uid() is null or pg_trigger_depth() > 1 then
        return new;
    end if;

    -- Only the jump *into* a closed state is of interest. A row that is already
    -- closed is handled below; a row that is leaving a live state is the normal
    -- transition.
    if old.status in ('completed', 'cancelled') then
        new.status := old.status;
        new.description := old.description;
        new.image_urls := old.image_urls;
        new.category_key := old.category_key;
        new.wilaya_code := old.wilaya_code;
        new.commune := old.commune;
        new.craftsman_id := old.craftsman_id;
        new.customer_id := old.customer_id;
        new.client_request_id := old.client_request_id;
        new.completed_at := old.completed_at;
    end if;

    return new;
end;
$$;

drop trigger if exists requests_evidence_guard on public.service_requests;
create trigger requests_evidence_guard
    before update on public.service_requests
    for each row execute function public.service_requests_evidence_guard();
