-- 016: request photos become private objects, readable only by the two parties.
--
-- schema.sql created the bucket with public = true and granted SELECT on every
-- object to every role:
--
--     create policy "request-photos-select-public"
--         on storage.objects for select
--         using (bucket_id = 'request-photos');
--
-- The app hands out the public URL
-- (`/storage/v1/object/public/request-photos/{userId}/{requestId}/{file}.jpg`),
-- which is permanent and unauthenticated. A photo of a customer's kitchen,
-- taken only to describe a leak, was reachable by anyone holding the link — no
-- session, no expiry, no revocation — and the request id in the same URL leads
-- to the public job description.
--
-- A private bucket is not enough by itself: a permissive SELECT policy still
-- exposes the object endpoint. Both are fixed here.
--
-- Clients now request a signed URL. Objects are never served by their stored
-- path, so a leaked old link is inert.
--
-- Idempotent.

-- 1) Private bucket.
update storage.buckets
   set public = false
 where id = 'request-photos';

-- 2) No anonymous reads. This is the policy that made the bucket's own privacy
--    irrelevant.
drop policy if exists "request-photos-select-public" on storage.objects;

-- 3) Only the two parties of a request may read its photos: the customer who
--    opened it, and the owner of the craftsman it was assigned to.
--
--    Object paths are `{userId}/{requestId}/{file}`, so the first folder is the
--    uploader and the second names the request. A craftsman reading a customer's
--    photo is not the uploader, so ownership of the first folder cannot be the
--    rule; the request has to decide.
drop policy if exists "request-photos-select-parties" on storage.objects;
create policy "request-photos-select-parties"
    on storage.objects for select
    to authenticated
    using (
        bucket_id = 'request-photos'
        and (
            -- The uploader always sees their own uploads.
            (select first_dir from (select unnest(storage.foldername(objects.name)) as first_dir) _ limit 1) = auth.uid()::text
            -- Or the reader is the customer of the request named in the path.
            or exists (
                select 1 from public.service_requests sr
                where sr.id::text = (select second_dir from (select (storage.foldername(objects.name))[2] as second_dir) _ limit 1)
                  and sr.customer_id = auth.uid()
            )
            -- Or the reader owns the craftsman the request was assigned to.
            or exists (
                select 1
                from public.service_requests sr
                join public.craftsmen c on c.id = sr.craftsman_id
                where sr.id::text = (select second_dir from (select (storage.foldername(objects.name))[2] as second_dir) _ limit 1)
                  and c.owner_id = auth.uid()
            )
        )
    );

-- 4) Uploads keep the existing user-scoped rule, restated so a device cannot
--    write into another user's folder.
drop policy if exists "request-photos-upload-own" on storage.objects;
create policy "request-photos-upload-own"
    on storage.objects for insert
    to authenticated
    with check (
        bucket_id = 'request-photos'
        and (select first_dir from (select unnest(storage.foldername(objects.name)) as first_dir) _ limit 1) = auth.uid()::text
    );
