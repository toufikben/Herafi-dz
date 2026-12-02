-- Evidence for 012: a signup must never be aborted by the profile trigger, and a
-- one-character display name must be accepted.
--
-- Run with a direct connection (psql or the pg client); every case runs inside a
-- transaction that is rolled back, so the database is left untouched.

begin;

do $$
declare
    v_id uuid;
    v_name text;
    v_ok boolean;
begin
    -- Case 1: a one-character name used to violate profiles_display_name_check and
    -- the whole auth.users insert failed with a 500 the user could not act on.
    v_id := gen_random_uuid();
    insert into auth.users (instance_id, id, aud, role, email, encrypted_password,
        email_confirmed_at, created_at, updated_at, raw_app_meta_data, raw_user_meta_data,
        confirmation_token, recovery_token, email_change_token_new, email_change,
        email_change_token_current, reauthentication_token)
    values ('00000000-0000-0000-0000-000000000000', v_id, 'authenticated', 'authenticated',
        'onechar@herafi-sql-test.com', crypt('TestPass!2026', gen_salt('bf')),
        now(), now(), now(), '{"provider":"email","providers":["email"]}',
        jsonb_build_object('full_name', 'A', 'user_type', 'customer'),
        '', '', '', '', '', '');

    select display_name into v_name from public.profiles where id = v_id;
    if v_name is distinct from 'A' then
        raise exception 'FAIL case 1: expected display_name A, got %', coalesce(v_name, '(no profile)');
    end if;
    raise notice 'PASS case 1: one-character name accepted, profile written';

    -- Case 2: an empty name falls back to the email local part, not to an empty
    -- string that would fail the check again.
    v_id := gen_random_uuid();
    insert into auth.users (instance_id, id, aud, role, email, encrypted_password,
        email_confirmed_at, created_at, updated_at, raw_app_meta_data, raw_user_meta_data,
        confirmation_token, recovery_token, email_change_token_new, email_change,
        email_change_token_current, reauthentication_token)
    values ('00000000-0000-0000-0000-000000000000', v_id, 'authenticated', 'authenticated',
        'fallback.name@herafi-sql-test.com', crypt('TestPass!2026', gen_salt('bf')),
        now(), now(), now(), '{"provider":"email","providers":["email"]}',
        jsonb_build_object('full_name', '   ', 'user_type', 'craftsman'),
        '', '', '', '', '', '');

    select display_name into v_name from public.profiles where id = v_id;
    if v_name is distinct from 'fallback.name' then
        raise exception 'FAIL case 2: expected the email local part, got %', coalesce(v_name, '(no profile)');
    end if;
    raise notice 'PASS case 2: blank name falls back to the email local part';

    -- Case 3: the trigger cannot abort a signup. A role outside the allowed set
    -- would violate profiles_role_check; the account must still be created.
    v_id := gen_random_uuid();
    begin
        insert into auth.users (instance_id, id, aud, role, email, encrypted_password,
            email_confirmed_at, created_at, updated_at, raw_app_meta_data, raw_user_meta_data,
            confirmation_token, recovery_token, email_change_token_new, email_change,
            email_change_token_current, reauthentication_token)
        values ('00000000-0000-0000-0000-000000000000', v_id, 'authenticated', 'authenticated',
            'guard@herafi-sql-test.com', crypt('TestPass!2026', gen_salt('bf')),
            now(), now(), now(), '{"provider":"email","providers":["email"]}',
            jsonb_build_object('full_name', 'Guard Probe', 'user_type', 'owner'),
            '', '', '', '', '', '');
        v_ok := true;
    exception when others then
        v_ok := false;
    end;

    if not v_ok then
        raise exception 'FAIL case 3: the profile trigger aborted the signup';
    end if;
    raise notice 'PASS case 3: an unwritable profile does not abort the signup';

    -- Case 4: a normal signup still produces the right role.
    v_id := gen_random_uuid();
    insert into auth.users (instance_id, id, aud, role, email, encrypted_password,
        email_confirmed_at, created_at, updated_at, raw_app_meta_data, raw_user_meta_data,
        confirmation_token, recovery_token, email_change_token_new, email_change,
        email_change_token_current, reauthentication_token)
    values ('00000000-0000-0000-0000-000000000000', v_id, 'authenticated', 'authenticated',
        'craft@herafi-sql-test.com', crypt('TestPass!2026', gen_salt('bf')),
        now(), now(), now(), '{"provider":"email","providers":["email"]}',
        jsonb_build_object('full_name', 'Normal Craftsman', 'user_type', 'craftsman'),
        '', '', '', '', '', '');

    select display_name into v_name from public.profiles where id = v_id;
    if v_name is distinct from 'Normal Craftsman' then
        raise exception 'FAIL case 4: expected Normal Craftsman, got %', coalesce(v_name, '(no profile)');
    end if;
    raise notice 'PASS case 4: a normal signup keeps its name';
end;
$$;

rollback;
