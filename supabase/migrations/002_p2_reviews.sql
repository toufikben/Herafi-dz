-- P2: verified two-way reviews.
-- Extends the existing reviews table without losing legacy ratings.
-- Apply after schema.sql. Safe to re-run.

-- 1) Extend reviews. Legacy rows keep their score but are excluded from
--    the verified average (they have no request_id / verification).
alter table public.reviews
    add column if not exists request_id uuid references public.service_requests(id) on delete set null,
    add column if not exists reviewer_name text,
    add column if not exists quality_score numeric(3,1),
    add column if not exists punctuality_score numeric(3,1),
    add column if not exists communication_score numeric(3,1),
    add column if not exists professionalism_score numeric(3,1),
    add column if not exists tags text[] not null default '{}',
    add column if not exists is_verified boolean not null default false;

-- Legacy rows are NOT verified. New verified reviews are tied to a request.
update public.reviews set is_verified = false where is_verified is null or request_id is null;
alter table public.reviews alter column is_verified set not null;

-- One verified review per request per reviewer. Legacy rows (request_id null)
-- are unaffected because NULLs are distinct in a unique index.
create unique index if not exists reviews_request_reviewer_unique_idx
    on public.reviews (request_id, reviewer_id)
    where request_id is not null;

-- Reviews are only allowed for completed requests. This is enforced by a
-- trigger below; the FK alone would allow reviews on open requests.

-- 2) Customer-side reviews (craftsman rates customer).
create table if not exists public.customer_reviews (
    id uuid primary key default gen_random_uuid(),
    request_id uuid not null references public.service_requests(id) on delete cascade,
    customer_id uuid not null references public.profiles(id) on delete cascade,
    craftsman_id uuid not null references public.craftsmen(id) on delete cascade,
    reviewer_id uuid not null references public.profiles(id) on delete cascade,
    score numeric(3,1) not null check (score between 0 and 10),
    clarity numeric(3,1) check (clarity between 0 and 10),
    punctuality numeric(3,1) check (punctuality between 0 and 10),
    payment_reliability numeric(3,1) check (payment_reliability between 0 and 10),
    respect numeric(3,1) check (respect between 0 and 10),
    comment text not null default '' check (char_length(comment) <= 500),
    tags text[] not null default '{}',
    is_verified boolean not null default true,
    created_at timestamptz not null default now(),
    unique (request_id, craftsman_id)
);

alter table public.customer_reviews enable row level security;

drop policy if exists "customer reviews are public" on public.customer_reviews;
drop policy if exists "craftsmen can create customer reviews" on public.customer_reviews;
drop policy if exists "reviewers can delete customer reviews" on public.customer_reviews;
create policy "customer reviews are public" on public.customer_reviews
    for select using (true);
create policy "craftsmen can create customer reviews" on public.customer_reviews
    for insert to authenticated with check (reviewer_id = auth.uid());
create policy "reviewers can delete customer reviews" on public.customer_reviews
    for delete to authenticated using (reviewer_id = auth.uid());

create index if not exists customer_reviews_customer_idx
    on public.customer_reviews (customer_id, created_at desc);
create index if not exists customer_reviews_request_reviewer_idx
    on public.customer_reviews (request_id, reviewer_id);

-- 3) Customer rating columns on profiles.
alter table public.profiles
    add column if not exists customer_rating_score numeric(3,1) not null default 0
        check (customer_rating_score between 0 and 10),
    add column if not exists customer_rating_count integer not null default 0
        check (customer_rating_count >= 0);

-- 4) Only completed requests may be reviewed; reviewer must be a party.
create or replace function public.review_request_guard()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_status text;
    v_customer uuid;
    v_owner uuid;
begin
    if new.request_id is null then
        -- Legacy import path: legacy rows stay unverified.
        new.is_verified := false;
        return new;
    end if;

    select status, customer_id into v_status, v_customer
    from public.service_requests where id = new.request_id;
    if not found then
        raise exception 'review request does not exist';
    end if;
    if v_status <> 'completed' then
        raise exception 'reviews require a completed request';
    end if;

    select c.owner_id into v_owner
    from public.craftsmen c where c.id = new.craftsman_id;
    if v_customer is distinct from new.reviewer_id
       and v_owner is distinct from new.reviewer_id then
        raise exception 'only request parties may review';
    end if;
    new.is_verified := true;
    return new;
end;
$$;

drop trigger if exists reviews_request_guard on public.reviews;
create trigger reviews_request_guard
before insert or update on public.reviews
for each row execute function public.review_request_guard();

drop trigger if exists customer_reviews_request_guard on public.customer_reviews;
create trigger customer_reviews_request_guard
before insert or update on public.customer_reviews
for each row execute function public.review_request_guard();

-- A craftsman cannot review their own profile (existing reviews_self_guard
-- handles craftsman_id -> owner_id). Add the symmetric customer-side guard:
create or replace function public.customer_review_self_guard()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    if new.customer_id = new.reviewer_id then
        raise exception 'cannot review yourself';
    end if;
    return new;
end;
$$;
drop trigger if exists customer_reviews_self_guard on public.customer_reviews;
create trigger customer_reviews_self_guard
before insert or update on public.customer_reviews
for each row execute function public.customer_review_self_guard();

-- 5) Verified ratings only. Legacy rows (is_verified = false) are excluded.
create or replace function public.refresh_craftsman_rating(cid uuid)
returns void language plpgsql security definer set search_path = public as $$
begin
    update public.craftsmen set
        rating_score = coalesce((
            select round(avg(score_ten)::numeric, 1) from public.reviews
            where craftsman_id = cid and is_verified
        ), 0),
        rating_count = (
            select count(*)::int from public.reviews
            where craftsman_id = cid and is_verified
        )
    where id = cid;
end;
$$;

create or replace function public.refresh_customer_rating(cid uuid)
returns void language plpgsql security definer set search_path = public as $$
begin
    update public.profiles set
        customer_rating_score = coalesce((
            select round(avg(score)::numeric, 1) from public.customer_reviews
            where customer_id = cid and is_verified
        ), 0),
        customer_rating_count = (
            select count(*)::int from public.customer_reviews
            where customer_id = cid and is_verified
        )
    where id = cid;
end;
$$;

create or replace function public.on_customer_review_change()
returns trigger language plpgsql security definer set search_path = public as $$
begin
    if tg_op = 'delete' then
        perform public.refresh_customer_rating(old.customer_id);
    else
        perform public.refresh_customer_rating(new.customer_id);
    end if;
    return new;
end;
$$;

drop trigger if exists customer_reviews_rating_refresh on public.customer_reviews;
create trigger customer_reviews_rating_refresh
after insert or update or delete on public.customer_reviews
for each row execute function public.on_customer_review_change();

-- Recalculate existing craftsmen once (legacy rows excluded -> score 0).
do $$
declare r record;
begin
    for r in select id from public.craftsmen loop
        perform public.refresh_craftsman_rating(r.id);
    end loop;
end $$;
