# Evidence — 018 a closed job stops moving

Applied to `herafi-dz` (`jyrastccksxfqclxrukp`) on 2026-12-03.

## The hole

017 froze the columns that decide trust. It left the job itself writable after
completion, reproduced against the live database:

```
ALLOWED | customer rewrites description of a COMPLETED request
ALLOWED | craftsman rewrites description of a COMPLETED request
ALLOWED | customer overwrites image_urls of a COMPLETED request
final:   {"description":"Original agreed job scope","i":"{}"}
```

The review hangs off that row. The reviewer explains a score by pointing at a
description and photos; if either party can replace both afterwards, the score
loses its referent:

* a craftsman who got two stars turns "fix the leaking kitchen sink" into a job
  he can plausibly answer for, so the rating looks unfair to every later reader;
* a craftsman who was paid late rewrites the scope to make the customer look
  unreasonable.

The location is the same problem in another direction: moving `wilaya_code`
after the fact relocates the job in every regional listing.

## The fix — `018_p2_closed_job_immutable.sql`

`service_requests_evidence_guard`: once `old.status` is `completed` or
`cancelled`, the guard restores `status`, `description`, `image_urls`,
`category_key`, `wilaya_code`, `commune`, `craftsman_id`, `customer_id`,
`client_request_id` and `completed_at` from `OLD`.

Server-side code runs with no JWT and bypasses the guard, so the 7-day
auto-complete and data repair keep working — verified separately:

```
auto_complete -> {"before":{"status":"in_progress"},"returned":1,
                  "after":{"status":"completed","stamped":true}}
refresh_revealed_ratings -> {"n":0}
```

## Proof — `supabase/tests/018_closed_job_immutable_test.sql`

Before:

```
FAIL FAIL case 1: the customer rewrote a completed job description
```

After:

```
NOTICE PASS case 1: a closed job description is immutable for the customer
NOTICE PASS case 2: a closed job description is immutable for the craftsman
NOTICE PASS case 3: a closed job keeps its photos
NOTICE PASS case 4: a closed job cannot change state again
NOTICE PASS case 5: a closed job stays in its wilaya
NOTICE PASS case 6: a live job is still editable
NOTICE PASS case 7: completion still works and stamps completed_at
SUMMARY all cases passed
```

Cases 6 and 7 are the counterweight: an in-progress job stays editable (the
parties clarify details while the work happens) and the customer's own
`in_progress -> completed` transition still works and still stamps
`completed_at`.

## No regression

```
012 4/4   013 5/5   014 5/5   015 3/3   016 2/2   017 7/7
p2_e2e.js 19/19
```
