# Evidence — 017 column ownership

Applied to `herafi-dz` (`jyrastccksxfqclxrukp`) on 2026-12-03.

## The audit

After 016 closed the storage hole, I audited every grant, policy, trigger and
`security definer` function on the live database, then tried to abuse each one
the way a modified client could. Six succeeded. This is not theory: each row
below is the value the database held *after* a client-role write.

```
craftsmen after self-update: {"is_verified":true,"rating_score":"10.0","rating_count":99}
profile after self-update:   {"role":"admin","customer_rating_score":"10.0","customer_rating_count":50}
completed_at after backdate: {"completed_at":"2026-11-02...","age":{"days":30}}
review after tamper:         {"created_at":"2027-...","future":true,"is_verified":true}
anon truncate:               succeeded
anon auto_complete_stale_requests(): succeeded
```

## What each one breaks

1. **`anon` could `TRUNCATE` every table.** The anon key ships inside the APK, so
   this needs no account at all — anyone could have wiped the product. This is
   the worst of the six.
2. **A craftsman could award himself the verified badge** and a 10.0 average.
   The badge is the product's promise; the server is supposed to be the only
   issuer (`review_request_guard` already enforces that reviews require a
   completed request — none of which matters if the badge can be written
   directly).
3. **A user could become `admin`** and invent his own customer rating.
4. **A customer could backdate `completed_at`** — the anchor of the blind-review
   window — and read the craftsman's review immediately, defeating the whole
   double-blind design from 014/015.
5. **A reviewer could move `created_at` forward** and keep the 24-hour edit
   window open forever.
6. **A visitor could run the scheduled jobs.** `refresh_revealed_ratings`
   recomputes every published average; `auto_complete_stale_requests` closes
   jobs.

## The fix

Two layers, because they fail differently:

* **Grants** — `TRUNCATE`, `REFERENCES` and `TRIGGER` are not subject to RLS, so
  they are revoked from `anon` and `authenticated` on every table. Anonymous
  keeps only what a logged-out catalogue needs: `SELECT` on `craftsmen` and
  `reviews`. Execute is revoked on the four maintenance functions.
* **Triggers** — the columns that decide trust are restored from `OLD` on every
  write, so a client that sends them has the value silently ignored instead of
  the whole request failing (which keeps an old APK working).

The guard has to distinguish a client write from the database's own recompute:
`on_review_change` calls `refresh_craftsman_rating`, which does an UPDATE while
the client's JWT is still in the session. `auth.uid()` alone would see that as a
client write and revert the rating — the first version of this migration did
exactly that and broke `E2E-12`/`E2E-13`. `pg_trigger_depth() > 1` is the
discriminator: a client write is depth 1, the internal recompute is deeper.

## Proof — `supabase/tests/017_column_ownership_test.sql`

Before (case 1 aborts the run, as it should):

```
NOTICE truncate cascades to table "bookmarks"
FAIL FAIL case 1: anon truncated the database
```

After:

```
NOTICE PASS case 1: anon cannot TRUNCATE the tables
NOTICE PASS case 2: the verified badge and rating are server-owned
NOTICE PASS case 3: role and customer rating are server-owned
NOTICE PASS case 4: completed_at is frozen once set
NOTICE PASS case 5: the review edit clock cannot be rewritten
NOTICE PASS case 6: the maintenance jobs are not callable by visitors
NOTICE PASS case 7: legitimate edits still work
SUMMARY all cases passed
```

Case 7 is the one that matters as much as the others: a craftsman can still edit
his name, phone, description and availability; a reviewer can still edit a review
inside 24h; a user can still edit his profile.

## No regression

```
012 4/4   013 5/5   014 5/5   015 3/3   016 2/2
p2_e2e.js 19/19
```

The e2e suite runs over real HTTP as three seeded users, which is why it caught
the recompute regression that the SQL tests alone did not.
