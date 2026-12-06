-- 026: remove the daily rate from the craftsman listing.
--
-- The price was removed from the product. It was never a quote: the platform
-- does not price a job, does not take payment, and the parties agree the price
-- between themselves over the phone. A published rate therefore told customers
-- to compare figures that meant nothing, and the client filtered by it.
--
-- Ordering matters. This migration is applied *after* an app release that no
-- longer reads or writes the column; running it first leaves every installed
-- app sending `daily_rate_dzd` in its upsert body, and PostgREST rejects an
-- unknown column with a 400 on the whole request, so a craftsman could not
-- save his profile at all.
--
-- Nothing depends on the column: no view, no function, and no index reference
-- it, so this is a plain DROP. The values are not copied anywhere on purpose —
-- a number the platform cannot honour is not worth preserving.

begin;

set local lock_timeout = '10s';
set local statement_timeout = '60s';

alter table public.craftsmen
    drop column if exists daily_rate_dzd;

commit;
