-- Privacy fix: deleting an account must remove its public craftsman profile.
--
-- craftsmen.owner_id was ON DELETE SET NULL, so when a user deleted their account
-- their published profile survived with owner_id = NULL: the name, phone and
-- WhatsApp number stayed publicly readable through the "published craftsmen are
-- public" policy, and nobody could ever manage or remove the row again.
--
-- CASCADE makes account deletion actually delete the profile. Orphans left by the
-- old behaviour are removed first (a craftsman with no owner can never be
-- managed by anyone, so it is dead weight).
-- Idempotent.

delete from public.craftsmen where owner_id is null;

alter table public.craftsmen
    drop constraint if exists craftsmen_owner_id_fkey;

alter table public.craftsmen
    add constraint craftsmen_owner_id_fkey
    foreign key (owner_id) references public.profiles(id) on delete cascade;
