-- P2-08 follow-up: the legacy permissive SELECT policy on public.reviews
-- ("reviews are public for published craftsmen") ORs with the reveal policy,
-- so any review of a published craftsman stayed readable and blind reviews
-- never took effect. Dropping it leaves "reviews visible when revealed" as the
-- only SELECT path. Legacy rows (request_id IS NULL) stay public because
-- review_is_revealed() returns true for a null request.
-- Idempotent.

drop policy if exists "reviews are public for published craftsmen" on public.reviews;

-- Keep the reveal helper consistent for anonymous readers of legacy rows.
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
              and sr.updated_at < now() - interval '7 days'
        );
$$;
