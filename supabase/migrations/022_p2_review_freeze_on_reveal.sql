-- 022: a verdict freezes the moment the other party can read it.
--
-- 004 froze reviews 24 hours after they were written and 021 gave DELETE the
-- same window. Both measure time, and time is the wrong measure: the blind
-- window closes the instant the counterpart posts, and the two writes can be
-- seconds apart. Reproduced against the live database:
--
--   RESULT 1 verdict visible to the craftsman before he reviews = 0
--   RESULT 2 verdict visible after he posts                     = 1
--   RESULT 3 he read it                                        = 2.0
--   RESULT 4 his own review withdrawn                           = 1
--   RESULT 5 verdict visible to him afterwards                   = 0
--
-- Blind reviews exist so that neither side can react to the other. A window
-- that can be opened, read and closed again defeats exactly that: post,
-- read, withdraw, and the counterpart answered a verdict they never chose to
-- share. The same 24 hours also allow rewriting the score *after* reading the
-- counterpart's, which is the worse version of the same hole.
--
-- The rule therefore becomes: a review is editable only while it is still blind
-- to the other party. `review_is_revealed(request_id)` is already the single
-- definition of "the curtain is open" (counterpart posted, or seven days passed
-- since completion), so the policies reuse it instead of inventing a second
-- clock.
--
-- Legitimate correction survives: a blind review can still be edited and
-- withdrawn inside its 24-hour window, which is what "I judged too fast"
-- actually means. Server-side code (cascade on account deletion, moderation)
-- runs without a JWT and is unaffected.

-- reviews: reviewer may edit only while the review is still blind.
drop policy if exists "reviewers can update reviews" on public.reviews;
create policy "reviewers can update reviews" on public.reviews
    for update to authenticated
    using (
        reviewer_id = auth.uid()
        and created_at > now() - interval '24 hours'
        and not public.review_is_revealed(request_id)
    )
    with check (
        reviewer_id = auth.uid()
        and created_at > now() - interval '24 hours'
        and not public.review_is_revealed(request_id)
    );

drop policy if exists "users can delete their own review" on public.reviews;
create policy "users can delete their own review" on public.reviews
    for delete to authenticated
    using (
        reviewer_id = auth.uid()
        and created_at > now() - interval '24 hours'
        and not public.review_is_revealed(request_id)
    );

-- customer_reviews shares the guard, the window and therefore the hole.
drop policy if exists "reviewers can update customer reviews" on public.customer_reviews;
create policy "reviewers can update customer reviews" on public.customer_reviews
    for update to authenticated
    using (
        reviewer_id = auth.uid()
        and created_at > now() - interval '24 hours'
        and not public.review_is_revealed(request_id)
    )
    with check (
        reviewer_id = auth.uid()
        and created_at > now() - interval '24 hours'
        and not public.review_is_revealed(request_id)
    );

drop policy if exists "reviewers can delete customer reviews" on public.customer_reviews;
create policy "reviewers can delete customer reviews" on public.customer_reviews
    for delete to authenticated
    using (
        reviewer_id = auth.uid()
        and created_at > now() - interval '24 hours'
        and not public.review_is_revealed(request_id)
    );
