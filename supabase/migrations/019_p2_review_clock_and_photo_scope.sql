-- 019: two fields a client could still move that change what other people see.
--
-- 1) `completed_at` is the blind-review clock (015). The guard only stamps it
--    when it is null, and the INSERT policy never constrained it, so a customer
--    could open a request pre-dated by any amount:
--
--      insert ... status='open', completed_at = now() - interval '30 days'
--
--    The 30-day-old value survives the real completion (the guard sees a
--    non-null value and leaves it), `review_is_revealed()` then answers true
--    immediately, and the review lands in the published average the moment it is
--    written. That is exactly what the blind window prevents: the craftsman
--    reads a one-star review before writing his own and can retaliate, or the
--    customer reads the craftsman's verdict and rewrites his.
--
--    Reproduced before this migration:
--
--      after insert:   status=open, completed_at=30 days ago
--      after complete: revealed = true
--      published average: 1.0 after 1 review
--
-- 2) `image_urls` accepted any value. Object paths are
--    `{uploaderId}/{requestId}/{file}` and the storage policy grants read
--    access by resolving the *second* folder to a request, so a customer could
--    point his request at `{strangerId}/{strangerRequestId}/photo.jpg` and hand
--    the craftsman a path that resolves against someone else's job.
--
-- Both are fixed in the triggers, so the column grants added by 017 stay as they
-- are and a client that writes the wrong value is corrected rather than having
-- its request rejected (an old APK must keep working).
--
-- Deliberately still accepted in `image_urls`:
--   * `http(s)://` — legacy rows carry a full URL, and the app may still store
--     one for a photo uploaded before 016;
--   * anything that is not an object path at all, including a local absolute
--     path, because that is how a photo whose upload failed is retried.
--
-- Idempotent.

-- ============================================================================
-- 1) The completion clock is server-owned.
-- ============================================================================

create or replace function public.set_request_completed_at()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    if tg_op = 'INSERT' then
        -- A client may not hand in a timestamp at all: the clock starts when the
        -- work is actually completed, not when the row is created.
        if auth.uid() is not null then
            new.completed_at := null;
        end if;
        return new;
    end if;

    -- Server-side callers (auto-complete, data repair) may date the row and
    -- their value wins.
    if auth.uid() is null or pg_trigger_depth() > 1 then
        if new.status = 'completed' and new.completed_at is null then
            new.completed_at := now();
        end if;
        return new;
    end if;

    -- A client never owns the clock. An already-stamped value is frozen by 018;
    -- an attempt to change it is discarded here rather than trusted.
    if old.completed_at is not null then
        new.completed_at := old.completed_at;
        return new;
    end if;

    if new.status = 'completed' then
        -- The genuine transition. Any value the client supplied alongside it is
        -- replaced by the server clock, so the blind window always starts now.
        new.completed_at := now();
    else
        -- Still live: the timestamp does not exist yet.
        new.completed_at := null;
    end if;

    return new;
end;
$$;

drop trigger if exists requests_completed_at on public.service_requests;
create trigger requests_completed_at
    before insert or update on public.service_requests
    for each row execute function public.set_request_completed_at();

-- ============================================================================
-- 2) A photo reference must resolve to this request.
-- ============================================================================

create or replace function public.service_request_photos_guard()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_ref text;
    v_parts text[];
begin
    -- Server-side code is trusted (backfills, imports).
    if auth.uid() is null or pg_trigger_depth() > 1 then
        return new;
    end if;
    -- A closed job is restored wholesale by service_requests_evidence_guard
    -- (018); validating here would turn that silent restore into an error and
    -- break an old client that patches a finished row.
    if tg_op = 'UPDATE' and old.status in ('completed', 'cancelled') then
        return new;
    end if;
    -- Only a write that actually changes the photos is validated. Rows created
    -- before this migration may hold a path this rule would reject, and an
    -- unrelated edit (a status change, a clarified description) must not fail
    -- because of a photo the caller did not touch.
    if tg_op = 'UPDATE' and new.image_urls is not distinct from old.image_urls then
        return new;
    end if;
    if new.image_urls is null then
        return new;
    end if;

    if array_length(new.image_urls, 1) > 9 then
        raise exception 'a request may carry at most 9 photos'
            using errcode = 'check_violation';
    end if;

    foreach v_ref in array new.image_urls loop
        v_ref := btrim(coalesce(v_ref, ''));
        if v_ref = '' then
            raise exception 'a photo reference may not be empty'
                using errcode = 'check_violation';
        end if;

        -- Anything that is not an object path is left alone: a legacy full URL,
        -- or a local file path the retry pass will upload later.
        if v_ref like '%://%' then
            continue;
        end if;

        v_parts := string_to_array(v_ref, '/');
        if array_length(v_parts, 1) < 3 then
            -- A bare name or a one-folder path is not an object path.
            continue;
        end if;

        -- `{uploaderId}/{requestId}/{file}`: the request named in the path must
        -- be the row the reference is stored on, otherwise the storage policy
        -- resolves the read against a different job.
        if v_parts[2] <> new.id::text then
            raise exception 'a photo must belong to the request it is attached to'
                using errcode = 'check_violation';
        end if;
        -- And the uploader folder must be one of the two parties, so a
        -- craftsman cannot attach a path under an unrelated account.
        if v_parts[1] not in (new.customer_id::text, auth.uid()::text) then
            raise exception 'a photo must be uploaded by a party of the request'
                using errcode = 'check_violation';
        end if;
    end loop;

    return new;
end;
$$;

drop trigger if exists requests_photos_guard on public.service_requests;
create trigger requests_photos_guard
    before insert or update on public.service_requests
    for each row execute function public.service_request_photos_guard();
