# Evidence — 014 blind rating aggregate

Applied to `herafi-dz` (`jyrastccksxfqclxrukp`) on 2026-12-02.

## Defect

`002`'s `refresh_craftsman_rating()` averaged every verified review:

```sql
select round(avg(score_ten)::numeric,1) from public.reviews
where craftsman_id = cid and is_verified
```

`craftsmen.rating_score` / `rating_count` are world-readable. So the instant ONE
side reviewed, everybody could poll the craftsman row, watch `rating_count` go up
and `rating_score` shift, and recover the hidden score:

```
hidden = new_avg * new_count - old_avg * old_count
```

`review_is_revealed()` hid the review TEXT but not its effect on the aggregate, so
the blind window was decorative.

A second, related defect: `on_customer_review_change()` refreshed only
`profiles.customer_rating_*`. When the craftsman answered a request, that is
exactly the write that reveals the customer's earlier review — and nothing
recomputed the craftsman average, so it stayed stale until an unrelated write
touched the table.

## Fix

`014_p2_blind_rating_aggregate.sql`:

* `refresh_craftsman_rating()` / `refresh_customer_rating()` count only
  `is_verified and review_is_revealed(request_id)`.
* `on_customer_review_change()` now refreshes BOTH aggregates.
* `refresh_revealed_ratings()` recomputes every row, scheduled by `pg_cron`
  every 15 minutes (`herafi-reveal-ratings`), because a reveal that happens by
  time alone has no write to trigger it.

## Proof — `supabase/tests/014_blind_rating_test.sql`

Before the migration:

```
FAIL FAIL case 1: the hidden review already moved the published rating (count=1, score=2.0)
```

After:

```
NOTICE PASS case 1: a hidden review does not move the published average
NOTICE PASS case 2: the review counts once both sides reviewed
NOTICE PASS case 3: a review revealed by the 7-day rule counts
NOTICE PASS case 4: the customer average follows the same reveal rule
NOTICE PASS case 5: a hidden customer review does not move the customer average
SUMMARY all cases passed
```

## Scheduled job

```
jobs  [{"jobname":"herafi-reveal-ratings","schedule":"*/15 * * * *","active":true}]
runs  [{"status":"succeeded","start_time":"2026-12-02T13:00:00.045Z"},
       {"status":"succeeded","start_time":"2026-12-02T12:45:00.124Z"}]
```

## No regression

* `supabase/tests/013_review_party_test.sql` — 5/5.
* `supabase/tests/p2_e2e.js` — 19/19 (run after 014).
* DB left clean: all public tables 0, `auth.users` 0.
