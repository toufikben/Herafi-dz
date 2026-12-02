-- Signup was failing outright for any account whose display name resolved to a
-- single character: profiles_display_name_check demanded at least 2, and the
-- handle_new_auth_user trigger inserted the name inside the auth.users insert, so
-- GoTrue returned 500 "new row for relation profiles violates check constraint".
-- The account was never created and the user could not register at all.
--
-- Two changes:
--   1. a one-character name is a legitimate name; the floor is 1, not 2
--   2. the trigger must never be able to fail a signup. A profile is derived data;
--      if it cannot be written the account still has to exist, otherwise the
--      person is locked out with a 500 they cannot act on. The fallback chain
--      ends at a constant, so the insert cannot raise.
--
-- Idempotent.

alter table public.profiles
    drop constraint if exists profiles_display_name_check;

alter table public.profiles
    add constraint profiles_display_name_check
    check (char_length(display_name) >= 1 and char_length(display_name) <= 80);

create or replace function public.handle_new_auth_user()
returns trigger
language plpgsql
security definer
set search_path to 'public'
as $$
declare
    v_name text;
begin
    -- Never abort the signup: fall back through the metadata name, the email
    -- local part and finally a constant.
    v_name := left(coalesce(nullif(btrim(new.raw_user_meta_data ->> 'full_name'), ''), ''), 80);
    if v_name = '' then
        v_name := left(coalesce(nullif(split_part(coalesce(new.email, ''), '@', 1), ''), 'member'), 80);
    end if;

    begin
        insert into public.profiles (id, display_name, phone, role)
        values (
            new.id,
            v_name,
            nullif(left(coalesce(new.raw_user_meta_data ->> 'phone', ''), 30), ''),
            case
                when lower(coalesce(new.raw_user_meta_data ->> 'user_type', 'CLIENT')) = 'craftsman'
                    then 'craftsman'
                else 'customer'
            end
        )
        on conflict (id) do update set
            display_name = excluded.display_name,
            phone = excluded.phone,
            role = excluded.role,
            updated_at = now();
    exception when others then
        -- A profile that cannot be written must not destroy the account. Log and
        -- continue; the app recreates the profile on its next ensureRemoteProfile.
        raise warning 'handle_new_auth_user: profile not created for % (%): %', new.id, new.email, sqlerrm;
    end;

    return new;
end;
$$;
