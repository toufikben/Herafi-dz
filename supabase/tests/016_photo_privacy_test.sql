-- Evidence for 016: request photos must not be world-readable.
--
-- schema.sql creates the bucket with public = true:
--
--     insert into storage.buckets (id, name, public)
--     values ('request-photos', 'request-photos', true)
--
-- and then grants every role, including anon, SELECT on every object:
--
--     create policy "request-photos-select-public"
--         on storage.objects for select
--         using (bucket_id = 'request-photos');
--
-- The app stores photos at `{userId}/{requestId}/{file}.jpg` and hands out the
-- public URL (`/storage/v1/object/public/request-photos/...`). Those URLs are
-- permanent and unauthenticated: a photo of a customer's kitchen, taken to
-- describe a leak, is reachable by anyone who ever sees the link — no session,
-- no expiry, no way to revoke. It is also enough to enumerate: the request id is
-- in the URL and the description of the job is in the public row it links to.
--
-- P1-09 asked for private objects with time-limited signed URLs.
--
-- Every case runs inside a transaction that is rolled back.

begin;

do $$
declare
    v_public boolean;
    v_anon_policy integer;
begin
    -- Case 1: the bucket is not public.
    select public into v_public from storage.buckets where id = 'request-photos';
    if v_public is null then
        raise exception 'FAIL case 1: the request-photos bucket is missing';
    end if;
    if v_public then
        raise exception 'FAIL case 1: request-photos is a public bucket, so every photo has a permanent unauthenticated URL';
    end if;
    raise notice 'PASS case 1: request-photos is a private bucket';

    -- Case 2: anon may not read objects. A SELECT policy that applies to anon is
    -- enough; the bucket being private is not sufficient on its own because a
    -- permissive policy still exposes the object endpoint.
    select count(*) into v_anon_policy
      from pg_policies
     where schemaname = 'storage'
       and tablename = 'objects'
       and cmd = 'SELECT'
       and (roles::text = '{public}' or roles::text like '%anon%');
    if v_anon_policy > 0 then
        raise exception 'FAIL case 2: % SELECT policy(ies) let anon read stored objects', v_anon_policy;
    end if;
    raise notice 'PASS case 2: anonymous visitors cannot read stored objects';
end;
$$;

rollback;
