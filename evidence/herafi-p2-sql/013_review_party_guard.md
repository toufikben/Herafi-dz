# Evidence — 013 review party guard

Applied to `herafi-dz` (`jyrastccksxfqclxrukp`) on 2026-12-02.

## Defect

`002`'s `review_request_guard()` verified only that the REVIEWER was a party of
the cited request:

```sql
if v_customer is distinct from new.reviewer_id
   and v_owner is distinct from new.reviewer_id then
    raise exception 'only request parties may review';
end if;
```

It never compared `new.craftsman_id` with `service_requests.craftsman_id`, nor
`customer_reviews.customer_id` with `service_requests.customer_id`. Two
consequences:

1. A customer could post a review for a job done by craftsman A while naming
   craftsman B. `refresh_craftsman_rating()` then recomputed B's published
   average from that row, so a competing craftsman's rating could be moved.
2. A craftsman could rate any customer id, including someone who never hired
   them, and move that profile's `customer_rating_score`.

## Fix

`013_p2_review_party_guard.sql` pins both directions to the request:

* `v_craftsman is distinct from new.craftsman_id` -> exception.
* on `customer_reviews` only, `v_customer is distinct from new.customer_id` ->
  exception. Kept in a nested block because `public.reviews` has no
  `customer_id` column and plpgsql does not guarantee short-circuit evaluation.
* Legacy rows (`request_id is null`) keep the old behaviour.

## Proof — `supabase/tests/013_review_party_test.sql`

Before the migration:

```
NOTICE PASS case 1: the request customer may rate the request craftsman
FAIL FAIL case 2: a review was attributed to a craftsman outside the request
```

After the migration:

```
NOTICE PASS case 1: the request customer may rate the request craftsman
NOTICE PASS case 2: a review cannot name a craftsman outside the request
NOTICE PASS case 3: a customer review cannot name a customer outside the request
NOTICE PASS case 4: the request craftsman may rate the request customer
NOTICE PASS case 5: the unrelated craftsman keeps a zero rating
SUMMARY all cases passed
residual test users: 0
residual test craftsmen: 0
```

## No regression

* `supabase/tests/p2_e2e.js` — 19/19 (run against the live project after 013).
* `supabase/tests/012_signup_guard_test.sql` — 4/4.
* `supabase/migrations/002_p2_reviews_test.sql` — structural assertions OK.

Database left clean afterwards: `craftsmen / reviews / customer_reviews /
service_requests / profiles / bookmarks` = 0, `auth.users` = 0.
