-- P0 fix: the `postgres` role's default ACL in schema `public` on this project
-- grants only Dxtm (TRUNCATE/REFERENCES/TRIGGER/MAINTAIN) to anon and
-- authenticated. Tables created by `postgres` therefore carry no
-- SELECT/INSERT/UPDATE/DELETE for the API roles, so every PostgREST call from
-- the app fails with "permission denied" before RLS is even evaluated.
--
-- Row Level Security is the real access-control layer here; these grants only
-- make the tables reachable so the policies can decide. Idempotent.

grant usage on schema public to anon, authenticated;

grant select on public.craftsmen         to anon, authenticated;
grant insert, update, delete on public.craftsmen to authenticated;

grant select on public.reviews           to anon, authenticated;
grant insert, update, delete on public.reviews to authenticated;

grant select on public.customer_reviews  to authenticated;
grant insert, update, delete on public.customer_reviews to authenticated;

grant select, insert, update, delete on public.service_requests to authenticated;

grant select, insert, update on public.profiles to authenticated;

grant select, insert, delete on public.bookmarks to authenticated;

-- Future tables created by `postgres` must not repeat the silent-failure trap.
alter default privileges for role postgres in schema public
    grant select on tables to anon;
alter default privileges for role postgres in schema public
    grant select, insert, update, delete on tables to authenticated;
alter default privileges for role postgres in schema public
    grant execute on functions to anon, authenticated;
