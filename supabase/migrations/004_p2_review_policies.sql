-- P2 patch: enforce P2-07/P2-08/P2-09 on top of 002.
-- Idempotent. Applied to herafi-dz.

-- P2-07: customer reviews are private to the customer, the craftsman, and any
-- craftsman who has an assigned request with that customer.
drop policy if exists "customer reviews are public" on public.customer_reviews;
drop policy if exists "customer reviews readable by parties" on public.customer_reviews;
create policy "customer reviews readable by parties" on public.customer_reviews
    for select to authenticated using (
        customer_id = auth.uid()
        or reviewer_id = auth.uid()
        or exists (
            select 1 from public.craftsmen c
            where c.id = customer_reviews.craftsman_id and c.owner_id = auth.uid()
        )
        or exists (
            select 1 from public.service_requests sr
            join public.craftsmen c on c.id = sr.craftsman_id
            where sr.customer_id = customer_reviews.customer_id
              and c.owner_id = auth.uid()
        )
    );

-- P2-09: reviews can be edited only by their reviewer within 24 hours.
drop policy if exists "reviewers can update reviews" on public.reviews;
create policy "reviewers can update reviews" on public.reviews
    for update to authenticated
    using (reviewer_id = auth.uid() and created_at > now() - interval '24 hours')
    with check (reviewer_id = auth.uid() and created_at > now() - interval '24 hours');

drop policy if exists "reviewers can update customer reviews" on public.customer_reviews;
create policy "reviewers can update customer reviews" on public.customer_reviews
    for update to authenticated
    using (reviewer_id = auth.uid() and created_at > now() - interval '24 hours')
    with check (reviewer_id = auth.uid() and created_at > now() - interval '24 hours');

-- P2-08: blind reviews. A review becomes visible only when both sides reviewed
-- the same request, or when 7 days have passed since request completion.
create or replace function public.review_is_revealed(p_request_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select
        p_request_id is null
        or exists (
            select 1 from public.reviews r
            join public.customer_reviews cr on cr.request_id = r.request_id
            where r.request_id = p_request_id
        )
        or exists (
            select 1 from public.service_requests sr
            where sr.id = p_request_id
              and sr.status = 'completed'
              and sr.updated_at < now() - interval '7 days'
        );
$$;

drop policy if exists "reviews are public" on public.reviews;
drop policy if exists "reviews visible when revealed" on public.reviews;
create policy "reviews visible when revealed" on public.reviews
    for select using (
        reviewer_id = auth.uid()
        or public.review_is_revealed(request_id)
    );

drop policy if exists "customer reviews readable by parties" on public.customer_reviews;
create policy "customer reviews readable by parties" on public.customer_reviews
    for select to authenticated using (
        (
            customer_id = auth.uid()
            or reviewer_id = auth.uid()
            or exists (
                select 1 from public.craftsmen c
                where c.id = customer_reviews.craftsman_id and c.owner_id = auth.uid()
            )
            or exists (
                select 1 from public.service_requests sr
                join public.craftsmen c on c.id = sr.craftsman_id
                where sr.customer_id = customer_reviews.customer_id
                  and c.owner_id = auth.uid()
            )
        )
        and (reviewer_id = auth.uid() or public.review_is_revealed(request_id))
    );
