-- 021: deleting a review is not a way around the 24-hour edit window.
--
-- 004 froze reviews one day after they were written:
--
--   create policy "reviewers can update reviews" on public.reviews
--       for update to authenticated
--       using (reviewer_id = auth.uid() and created_at > now() - interval '24 hours');
--
-- but the matching DELETE policy kept no time condition at all:
--
--   create policy "users can delete their own review" on public.reviews
--       for delete to authenticated using (reviewer_id = auth.uid());
--
-- Comprehensive audit, reproduced against the live database:
--
--   A rows changed by update after 24h = 0      <- the edit window is closed
--   B rows deleted                      = 1      <- ... but the row can be removed
--   C rows inserted after delete        = 1      <- ... and written again
--   D final score on the row            = 1.0    <- the 9.0 the craftsman read is gone
--   E craftsman published rating         = 1.0    <- the public average moved
--
-- So a frozen verdict was never frozen: delete + reinsert is an edit that resets
-- the clock (020 stamps the new row with `now()`), and the rating trigger
-- recomputes on both the delete and the insert, so the craftsman's published
-- average is dragged from 9.0 to 1.0 long after the review was revealed.
--
-- A withdrawal is a real 24-hour action — "I judged too fast, remove it" — so the
-- fix is not to forbid deletion, it is to give DELETE the same window as UPDATE.
-- server-side code (cascade when an account is deleted, moderation) runs with no
-- JWT and is unaffected: the policy only ever applied to `authenticated`.
--
-- Idempotent.

-- reviews: the reviewer may withdraw a review only while it is still editable.
drop policy if exists "users can delete their own review" on public.reviews;
create policy "users can delete their own review" on public.reviews
    for delete to authenticated
    using (reviewer_id = auth.uid() and created_at > now() - interval '24 hours');

-- customer_reviews shares the guard, the window and therefore the hole.
drop policy if exists "reviewers can delete customer reviews" on public.customer_reviews;
create policy "reviewers can delete customer reviews" on public.customer_reviews
    for delete to authenticated
    using (reviewer_id = auth.uid() and created_at > now() - interval '24 hours');
