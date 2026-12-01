-- The request-photos bucket had no file size limit and no MIME allow-list, so any
-- authenticated user could upload arbitrarily large or non-image objects into
-- their own folder and pay for the storage. The client compresses to JPEG before
-- uploading; this is the server-side ceiling that actually holds.
-- Idempotent.

update storage.buckets
set file_size_limit = 5 * 1024 * 1024,
    allowed_mime_types = array['image/jpeg', 'image/png', 'image/webp']
where id = 'request-photos';
