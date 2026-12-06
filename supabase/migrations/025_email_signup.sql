-- 025: registration with an email and a password that does not depend on SMTP.
--
-- The project runs with `mailer_autoconfirm = false` and no custom SMTP:
-- every `POST /auth/v1/signup` makes GoTrue send a confirmation email through
-- the shared built-in sender, which only delivers to project team addresses
-- and is rate limited (HTTP 429 `over_email_send_rate_limit`). Sign-up
-- therefore failed for every real user, and the app only offered phone OTP,
-- whose SMS provider is not configured either.
--
-- This function creates the account the way GoTrue would (bcrypt password,
-- confirmed email, one `email` identity) and returns a JSON result instead of
-- raising, so the client can show a precise message. The app then signs in
-- with the normal password grant. Password hashing uses bcrypt cost 10, the
-- same algorithm GoTrue verifies against.
--
-- Trade-off: the address is not verified by email. That is already true for
-- the rest of the product (no SMTP, no SMS), and it is reversible: once a
-- custom SMTP provider is configured, the app can switch back to GoTrue
-- sign-up without changing accounts created here. The account is a normal
-- `auth.users` row, so password reset, GoTrue login and RLS all keep working.
--
-- Abuse: the function is callable by `anon`, as sign-up must be. It rejects
-- invalid addresses, short passwords and duplicates. Rate limiting an
-- unauthenticated RPC needs the client IP, which PostgREST does not expose;
-- a captcha/Edge Function can be added in front later without touching the
-- model.

create or replace function public.register_email_account(
    p_email text,
    p_password text,
    p_full_name text default '',
    p_user_type text default 'CLIENT',
    p_phone text default null,
    p_wilaya_code integer default null
) returns jsonb
language plpgsql
security definer
set search_path = public, auth, extensions
as $$
declare
    v_email text := lower(btrim(coalesce(p_email, '')));
    v_password text := coalesce(p_password, '');
    v_name text := btrim(coalesce(p_full_name, ''));
    v_type text := upper(btrim(coalesce(p_user_type, 'CLIENT')));
    v_phone text := nullif(btrim(coalesce(p_phone, '')), '');
    v_id uuid := gen_random_uuid();
    v_now timestamptz := now();
begin
    if v_email !~ '^[^@[:space:]]+@[^@[:space:]]+\.[^@[:space:]]{2,}$' then
        return jsonb_build_object('ok', false, 'error', 'invalid_email');
    end if;
    if length(v_password) < 8 or octet_length(v_password) > 72 then
        -- bcrypt silently ignores bytes after 72; rejecting is clearer than
        -- accepting a password whose tail never matters.
        return jsonb_build_object('ok', false, 'error', 'weak_password');
    end if;
    if v_type not in ('CLIENT', 'CRAFTSMAN') then
        return jsonb_build_object('ok', false, 'error', 'invalid_user_type');
    end if;
    if exists (select 1 from auth.users u where lower(u.email) = v_email) then
        return jsonb_build_object('ok', false, 'error', 'email_taken');
    end if;

    insert into auth.users (
        instance_id, id, aud, role, email, encrypted_password,
        email_confirmed_at, created_at, updated_at,
        confirmation_token, recovery_token, email_change_token_new, email_change,
        raw_app_meta_data, raw_user_meta_data, is_sso_user, is_anonymous
    ) values (
        '00000000-0000-0000-0000-000000000000',
        v_id,
        'authenticated',
        'authenticated',
        v_email,
        crypt(v_password, gen_salt('bf', 10)),
        v_now,
        v_now,
        v_now,
        '', '', '', '',
        jsonb_build_object('provider', 'email', 'providers', jsonb_build_array('email')),
        jsonb_strip_nulls(jsonb_build_object(
            'full_name', nullif(v_name, ''),
            'user_type', v_type,
            'phone', v_phone,
            'wilaya_code', p_wilaya_code
        )),
        false,
        false
    );

    insert into auth.identities (
        id, user_id, identity_data, provider, provider_id,
        last_sign_in_at, created_at, updated_at
    ) values (
        gen_random_uuid(),
        v_id,
        jsonb_build_object(
            'sub', v_id::text,
            'email', v_email,
            'email_verified', true
        ),
        'email',
        v_id::text,
        v_now,
        v_now,
        v_now
    );

    return jsonb_build_object('ok', true, 'id', v_id, 'email', v_email);
exception
    when unique_violation then
        -- Two concurrent sign-ups, or an identity created between the check
        -- and the insert.
        return jsonb_build_object('ok', false, 'error', 'email_taken');
end;
$$;

revoke all on function public.register_email_account(text, text, text, text, text, integer) from public;
grant execute on function public.register_email_account(text, text, text, text, text, integer) to anon, authenticated;

comment on function public.register_email_account(text, text, text, text, text, integer) is
    'Email+password sign-up that works without SMTP. Returns {"ok":true,"id","email"} or {"ok":false,"error"}.';
