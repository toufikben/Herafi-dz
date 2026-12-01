-- P2-03: a customer may review the same craftsman once per request.
--
-- The legacy UNIQUE (craftsman_id, reviewer_id) from schema.sql still exists and
-- blocks the second review: a customer who hires the same craftsman twice can
-- only ever rate the first job. Replace it with
--   * UNIQUE (request_id, reviewer_id)  -- one review per request per author
--   * UNIQUE (craftsman_id, reviewer_id) WHERE request_id IS NULL
--     -- keeps the old one-review-per-craftsman rule for legacy rows only.
-- Idempotent.

alter table public.reviews
    drop constraint if exists reviews_craftsman_id_reviewer_id_key;

create unique index if not exists reviews_request_reviewer_unique_idx
    on public.reviews (request_id, reviewer_id)
    where request_id is not null;

create unique index if not exists reviews_legacy_craftsman_reviewer_unique_idx
    on public.reviews (craftsman_id, reviewer_id)
    where request_id is null;
