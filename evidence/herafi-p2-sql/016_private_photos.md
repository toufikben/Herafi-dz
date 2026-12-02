# Evidence — 016 private request photos

Applied to `herafi-dz` (`jyrastccksxfqclxrukp`) on 2026-12-02.

## Defect (P1-09, still open)

`schema.sql` created the bucket world-readable and then granted SELECT on every
object to every role:

```sql
insert into storage.buckets (id, name, public)
values ('request-photos', 'request-photos', true);

create policy "request-photos-select-public"
    on storage.objects for select
    using (bucket_id = 'request-photos');
```

The app stored photos at `{userId}/{requestId}/{file}.jpg` and handed out the
public URL `/storage/v1/object/public/request-photos/...`.

Consequences:

* A photo of a customer's kitchen, taken only to describe a leak, was reachable
  by anyone holding the link — no session, no expiry, no revocation.
* The request id sits in the same URL and leads to the public job description,
  so the two together identify the customer's address and problem.
* `011` had added size and MIME limits, which addresses abuse but not privacy.

## Fix — `016_p2_private_photos.sql`

* `storage.buckets.public = false`.
* Dropped `request-photos-select-public`.
* `request-photos-select-parties`: only the uploader, the customer of the request
  named in the path, or the owner of the craftsman assigned to it may read.
* Uploads stay user-scoped (a device cannot write into another user's folder).

## Client side

A private bucket breaks the public URLs, so the app was changed with it:

* `SupabaseStorage.upload*` now returns the **object path**, not a public URL.
* `PhotoUrlResolver` turns a stored value into the authenticated endpoint
  (`/object/authenticated/...`), and rewrites legacy `/object/public/...` rows so
  old reviews still render.
* `SupabaseImageAuthInterceptor` + `HerafiApplication` give Coil the anon key and
  the session token — only for our own storage host, never a third-party image.
* `ServiceRequestsDialog` resolves each thumbnail before loading it.

## Proof — `supabase/tests/016_photo_privacy_test.sql`

Before:

```
FAIL FAIL case 1: request-photos is a public bucket, so every photo has a permanent unauthenticated URL
```

After:

```
NOTICE PASS case 1: request-photos is a private bucket
NOTICE PASS case 2: anonymous visitors cannot read stored objects
SUMMARY all cases passed
```

Live state:

```
bucket    [{"id":"request-photos","public":false}]
policies  ["request-photos-manage-own|UPDATE|{authenticated}",
           "request-photos-delete-own|DELETE|{authenticated}",
           "request-photos-select-parties|SELECT|{authenticated}",
           "request-photos-upload-own|INSERT|{authenticated}"]
```

## Kotlin proof

`PhotoUrlResolverTest` — 6 cases: a stored path becomes an authenticated URL, a
legacy public link is rewritten and never returned as-is, local previews pass
through, an already-authenticated URL is untouched, unusable input yields null,
and the uploader no longer emits a public URL.

## No regression

`p2_e2e.js` 19/19, `015` 3/3, `014` 5/5, `013` 5/5, `012` 4/4. DB left clean.
