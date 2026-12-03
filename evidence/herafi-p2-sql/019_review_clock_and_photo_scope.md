## Two fields that still decided what other people see

### 1. The blind-review clock could be pre-dated by the client

`completed_at` is the anchor for the blind window (015): `review_is_revealed()` compares it against `now() - 7 days`. The stamping trigger only wrote a value **when it was null**, and the INSERT policy never constrained the column. So a customer could open a request already dated:

```
after insert:   status=open, completed_at=2026-11-03 (30 days ago)
after complete: revealed = true
published average: 1.0 after a single review
```

The 30-day-old value survived the real completion, the review was immediately part of the published average, and the blind window — the whole reason 014/015 exist — did nothing. The craftsman reads a one-star review before writing his own and can retaliate; the customer reads the craftsman's verdict and rewrites his.

### 2. `image_urls` accepted any path

Object paths are `{uploaderId}/{requestId}/{file}`, and the storage policy (016) resolves the **second** folder to a request to decide read access. A customer could point his request at `{strangerId}/{strangerRequestId}/photo.jpg`, and the craftsman working his job would be handed a path that the policy resolves against someone else's request.

## The fix (`019_p2_review_clock_and_photo_scope.sql`)

**`set_request_completed_at`** is now server-owned:

| situation | result |
|---|---|
| INSERT by a client | `completed_at` forced to null |
| UPDATE, already stamped | restored from `OLD` (frozen) |
| UPDATE into `completed`, client | replaced with `now()` |
| UPDATE on a live row, client | forced to null |
| no JWT (cron, repair) | value wins; stamped if null |

**`service_request_photos_guard`** validates only a write that actually changes `image_urls`, and only on a row that is not already closed:

- at most 9 references;
- an object path must name **this** request in its second folder;
- and a party of this request in its first folder;
- left alone: `http(s)://` (legacy rows) and anything that is not object path-shaped, including the local absolute path the retry pass stores.

The guards correct the value instead of rejecting the request, so an old APK keeps working.

## Evidence

```
NOTICE PASS case 1: completed_at cannot be pre-dated at creation
NOTICE PASS case 2: completion stamps a fresh completed_at
NOTICE PASS case 3: a fresh completion keeps the blind window closed
NOTICE PASS case 4: completed_at cannot be back-dated after creation
NOTICE PASS case 5: a photo in the customer's own chapter is accepted
NOTICE PASS case 6: a photo cannot be attached through another request
NOTICE PASS case 7: a photo in a foreign folder is refused
NOTICE PASS case 7b: a bare filename is not treated as an object path
NOTICE PASS case 7c: the photo list is bounded
NOTICE PASS case 8: local retry paths and legacy URLs are kept
SUMMARY all cases passed
```

Case 1 was red before the migration (`FAIL case 1: the client pre-dated completed_at at insert (2026-11-03 08:37:01)`).

## No regression

```
012 4/4   013 5/5   014 5/5   015 3/3   016 2/2   017 7/7   018 7/7   019 10/10
p2_e2e.js 19/19
auto_complete -> in_progress -> completed, completed_at stamped
refresh_revealed_ratings -> n=0
```

Cases 6 and 7c of 018 needed the guard scoped: the closed-job restore and an unrelated edit on a pre-existing row must not fail on a photo the caller did not touch.
