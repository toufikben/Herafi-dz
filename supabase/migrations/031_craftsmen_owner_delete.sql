-- 031: owners can delete their own craftsman row.
--
-- The app has always intended this: CraftsmanRepository.deleteOwnedCraftsman
-- deletes the local row and then DELETEs rest/v1/craftsmen?owner_id=eq.*,
-- and 006 already grants DELETE on the table to authenticated. But the only
-- owner policy ever created ("owners can manage own craftsmen", schema.sql)
-- is FOR UPDATE, so with RLS enabled every REST delete silently matched
-- zero rows: the remote craftsman survived, kept appearing in the public
-- directory (status='published'), and came back on the next sync.
--
-- Surfaced by the ad-request emulator test (evidence runs 48524644553 /
-- 48527371138): the test's cleanup delete was a no-op and the next run hit
-- craftsmen_owner_unique_idx on insert.
--
-- Scope stays narrow: an owner may delete only rows they own. Deleting a
-- craftsman cascades ad_requests, reviews, sponsored_listings and purchases
-- (all FKs are ON DELETE CASCADE), which is the same end state the app's
-- local delete already produces.
--
-- Idempotent.

drop policy if exists "owners can delete own craftsmen" on public.craftsmen;
create policy "owners can delete own craftsmen"
    on public.craftsmen for delete to authenticated
    using (owner_id = auth.uid());
