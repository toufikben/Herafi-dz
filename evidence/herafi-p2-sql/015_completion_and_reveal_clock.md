# Evidence — 015 completion fallback and reveal clock

Applied to `herafi-dz` (`jyrastccksxfqclxrukp`) on 2026-12-02.

## Defect 1 — the 7-day completion fallback never ran

`003_p2_completion.sql` defines `auto_complete_stale_requests()` and tries to
schedule it:

```sql
if exists (select 1 from pg_extension where extname = 'pg_cron') then
    perform cron.schedule('herafi-auto-complete', '0 3 * * *', ...);
else
    raise notice 'pg_cron not installed; call auto_complete_stale_requests() from a scheduler';
end if;
```

When `003` ran, **pg_cron was not installed**, so it took the `else` branch and
printed a notice. `pg_cron` was installed later, by `014`. Nothing rescheduled
the job.

Consequence: the fallback that moves a request stuck in `in_progress` to
`completed` — the only way many requests ever become reviewable — had never
executed once. `cron.job` before the fix:

```
[{"jobname":"herafi-reveal-ratings","schedule":"*/15 * * * *"}]
```

## Defect 2 — the blind window could stay closed forever

`review_is_revealed()` measured the 7 days from `service_requests.updated_at`:

```sql
and sr.updated_at < now() - interval '7 days'
```

`set_updated_at()` rewrites `updated_at` on **any** update. Adding a photo,
correcting the commune, any later write reset the clock. A review could stay
hidden indefinitely while the other party waited for it to appear, and the
customer's own average stayed frozen with it.

## Fix — `015_p2_completion_and_reveal_clock.sql`

- `service_requests.completed_at`, stamped once by `set_request_completed_at()`
  when the row first becomes `completed` and frozen afterwards.
- Legacy completed rows back-filled from `updated_at`.
- `review_is_revealed()` now measures from
  `coalesce(completed_at, updated_at)`.
- The scheduling block **raises** when pg_cron is absent instead of printing a
  notice and moving on — a silent no-op is what caused defect 1.

## Proof — `supabase/tests/015_completion_schedule_test.sql`

Before the migration:

```
FAIL FAIL case 1: herafi-auto-complete is not scheduled, so the 7-day fallback never runs
```

After:

```
NOTICE PASS case 1: the auto-complete fallback is scheduled
NOTICE PASS case 2: the fallback completes a request stuck in progress for 7 days
NOTICE PASS case 3: a later write does not restart the reveal clock
SUMMARY all cases passed
```

## Scheduled jobs after the fix

```
jobs  [{"jobname":"herafi-reveal-ratings","schedule":"*/15 * * * *","active":true},
       {"jobname":"herafi-auto-complete","schedule":"0 3 * * *","active":true}]
runs  [{"status":"succeeded","start_time":"2026-12-02T18:15:00.181Z"}, ...]
```

## No regression

- `supabase/tests/014_blind_rating_test.sql` — 5/5 (case 3 updated to back-date
  `completed_at`, which is what the window now reads).
- `supabase/tests/013_review_party_test.sql` — 5/5.
- `supabase/tests/012_signup_guard_test.sql` — 4/4.
- `supabase/tests/p2_e2e.js` — 19/19.
- DB left clean: all public tables 0, `auth.users` 0.
