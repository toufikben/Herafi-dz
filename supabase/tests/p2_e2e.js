#!/usr/bin/env node
/*
 * P2 end-to-end verification against a real Supabase project.
 *
 * Migrations 002..008 fix the review system, the API grants and the completion
 * authority. This script proves the whole chain through the public REST API —
 * the same path the Android app uses — instead of only inspecting definitions:
 *
 *   * anon reads published craftsmen but never customer reviews
 *   * a review requires a completed request; a duplicate is rejected
 *   * the craftsman cannot complete a job, the customer can
 *   * both review directions land and the ratings are written back to profiles
 *   * the craftsman average equals the verified average in the database
 *
 * Requires the `pg` package (`npm i pg`) and a direct Postgres connection string.
 *
 *   SUPABASE_DB_URL='postgres://postgres.<ref>:<password>@aws-1-<region>.pooler.supabase.com:6543/postgres' \
 *   SUPABASE_URL='https://<ref>.supabase.co' \
 *   SUPABASE_ANON_KEY='<anon key>' \
 *   node supabase/tests/p2_e2e.js
 *
 * Fixtures use reserved example.com addresses, so they can never collide with a
 * real account. The script deletes and re-creates only its own two accounts.
 */
const { Client } = require('pg');

const DB_URL = process.env.SUPABASE_DB_URL;
const BASE = process.env.SUPABASE_URL;
const ANON = process.env.SUPABASE_ANON_KEY;
const PW = process.env.P2_E2E_PASSWORD || 'e2eP2pass!2026';

if (!DB_URL || !BASE || !ANON) {
  console.error('set SUPABASE_DB_URL, SUPABASE_URL and SUPABASE_ANON_KEY');
  process.exit(2);
}

const ids = {};

const sql = async (q, p) => {
  const c = new Client({ connectionString: DB_URL, ssl: { rejectUnauthorized: false } });
  await c.connect();
  const r = await c.query(q, p);
  await c.end();
  return r;
};

async function mkUser(email) {
  await sql('delete from auth.users where email = $1', [email]);
  // GoTrue scans the token columns as text: leaving them NULL makes every
  // password login fail with "Database error querying schema", even though a
  // real signup stores '' there. The fixture must match that shape.
  const r = await sql(
    `insert into auth.users (instance_id,id,aud,role,email,encrypted_password,email_confirmed_at,created_at,updated_at,raw_app_meta_data,raw_user_meta_data,
        confirmation_token,recovery_token,email_change_token_new,email_change,email_change_token_current,reauthentication_token)
     values ('00000000-0000-0000-0000-000000000000',gen_random_uuid(),'authenticated','authenticated',$1,crypt($2,gen_salt('bf')),now(),now(),now(),'{"provider":"email","providers":["email"]}','{}',
        '','','','','','')
     returning id`,
    [email, PW]
  );
  const id = r.rows[0].id;
  // GoTrue resolves a password login through auth.identities, whose `email`
  // column is GENERATED from identity_data->>'email'.
  await sql(
    `insert into auth.identities (id,provider_id,user_id,identity_data,provider,last_sign_in_at,created_at,updated_at)
     values (gen_random_uuid(),$1::text,$2::uuid,jsonb_build_object('sub',$2::text,'email',$3::text,'email_verified',true),'email',now(),now(),now())`,
    [id, id, email]
  );
  return id;
}

async function signIn(email) {
  const res = await fetch(`${BASE}/auth/v1/token?grant_type=password`, {
    method: 'POST',
    headers: { apikey: ANON, 'Content-Type': 'application/json' },
    body: JSON.stringify({ email, password: PW })
  });
  const j = await res.json();
  if (!res.ok) throw new Error(`signIn ${email} ${res.status} ${JSON.stringify(j)}`);
  return j.access_token;
}

const headers = (t) => ({ apikey: ANON, Authorization: `Bearer ${t}`, 'Content-Type': 'application/json' });

const rest = async (t, path, opts = {}) => {
  const res = await fetch(`${BASE}/rest/v1/${path}`, { ...opts, headers: { ...headers(t), ...(opts.headers || {}) } });
  const txt = await res.text();
  let body;
  try { body = JSON.parse(txt); } catch (_) { body = txt; }
  return { status: res.status, body };
};

const results = [];
const check = (name, ok, detail) => results.push({ name, ok, detail });
const dump = () => results.forEach((r) => console.log(r.ok ? 'PASS' : 'FAIL', '|', r.name, '|', r.detail));

(async () => {
  const CUST = 'e2e.cust@example.com';
  const OWNER = 'e2e.craft@example.com';

  ids.cust = await mkUser(CUST);
  ids.owner = await mkUser(OWNER);

  await sql(
    `insert into public.profiles (id,display_name,role) values ($1,'E2E Customer','customer'),($2,'E2E Craftsman','craftsman')
     on conflict (id) do update set role = excluded.role, display_name = excluded.display_name`,
    [ids.cust, ids.owner]
  );

  const tcust = await signIn(CUST);
  const towner = await signIn(OWNER);
  check('E2E-01 email sign-in works', !!tcust && !!towner, 'both tokens issued');

  const crude = await rest(towner, 'craftsmen', {
    method: 'POST',
    headers: { Prefer: 'return=representation' },
    body: JSON.stringify({ owner_id: ids.owner, name: 'E2E Craftsman', category_key: 'BUILDER', wilaya_code: '16', commune: 'Alger', phone: '+213555000222', description: 'e2e', status: 'published', is_available: true })
  });
  check('E2E-02 craftsman insert via REST', crude.status === 201, `${crude.status} ${JSON.stringify(crude.body).slice(0, 160)}`);
  const craftsman = Array.isArray(crude.body) ? crude.body[0] : null;
  if (!craftsman) { dump(); process.exit(1); }
  ids.craft = craftsman.id;

  const anonList = await rest(ANON, `craftsmen?select=id,name&status=eq.published&id=eq.${ids.craft}`);
  check('E2E-03 anon reads published craftsman', anonList.status === 200 && Array.isArray(anonList.body) && anonList.body.length === 1, `${anonList.status} rows=${Array.isArray(anonList.body) ? anonList.body.length : '?'}`);

  const sreq = await rest(tcust, 'service_requests', {
    method: 'POST',
    headers: { Prefer: 'return=representation' },
    body: JSON.stringify({ client_request_id: crypto.randomUUID(), customer_id: ids.cust, craftsman_id: ids.craft, category_key: 'BUILDER', wilaya_code: '16', commune: 'Alger', description: 'e2e job for verification' })
  });
  check('E2E-04 customer creates request', sreq.status === 201, `${sreq.status} ${JSON.stringify(sreq.body).slice(0, 200)}`);
  const req = Array.isArray(sreq.body) ? sreq.body[0] : null;
  if (!req) { dump(); process.exit(1); }

  const early = await rest(tcust, 'reviews', {
    method: 'POST',
    headers: { Prefer: 'return=representation' },
    body: JSON.stringify({ id: crypto.randomUUID(), craftsman_id: ids.craft, reviewer_id: ids.cust, score_ten: 9, comment: 'too early', request_id: req.id })
  });
  check('E2E-05 review on open request rejected', early.status >= 400, `${early.status} ${JSON.stringify(early.body).slice(0, 140)}`);

  const acc = await rest(towner, `service_requests?id=eq.${req.id}`, { method: 'PATCH', headers: { Prefer: 'return=representation' }, body: JSON.stringify({ status: 'in_progress' }) });
  check('E2E-06 craftsman moves request to in_progress', acc.status === 200 && (Array.isArray(acc.body) ? acc.body[0]?.status === 'in_progress' : false), `${acc.status} ${JSON.stringify(acc.body).slice(0, 140)}`);

  const badComplete = await rest(towner, `service_requests?id=eq.${req.id}`, { method: 'PATCH', headers: { Prefer: 'return=representation' }, body: JSON.stringify({ status: 'completed' }) });
  const still = ((await rest(tcust, `service_requests?select=status&id=eq.${req.id}`)).body || [])[0]?.status;
  check('E2E-07 craftsman cannot complete the request', still !== 'completed', `patch=${badComplete.status} status=${still}`);

  const done = await rest(tcust, `service_requests?id=eq.${req.id}`, { method: 'PATCH', headers: { Prefer: 'return=representation' }, body: JSON.stringify({ status: 'completed' }) });
  check('E2E-08 customer confirms completion', done.status === 200 && (Array.isArray(done.body) ? done.body[0]?.status === 'completed' : false), `${done.status} ${JSON.stringify(done.body).slice(0, 160)}`);

  const rev = await rest(tcust, 'reviews', {
    method: 'POST',
    headers: { Prefer: 'return=representation' },
    body: JSON.stringify({ id: crypto.randomUUID(), craftsman_id: ids.craft, reviewer_id: ids.cust, score_ten: 9, comment: 'excellent work', request_id: req.id, reviewer_name: 'E2E Customer' })
  });
  check('E2E-09 customer reviews after completion', rev.status === 201, `${rev.status} ${JSON.stringify(rev.body).slice(0, 180)}`);

  // The 24-hour correction window is real, but only while the review is still
  // blind (022). Edit it now, before the craftsman posts his own verdict.
  const updBlind = await rest(tcust, `reviews?request_id=eq.${req.id}&reviewer_id=eq.${ids.cust}`, { method: 'PATCH', headers: { Prefer: 'return=representation' }, body: JSON.stringify({ comment: 'edited within 24h' }) });
  check('E2E-09b blind review is editable within 24h', updBlind.status === 200 && (Array.isArray(updBlind.body) ? updBlind.body[0]?.comment === 'edited within 24h' : false), `${updBlind.status} ${JSON.stringify(updBlind.body).slice(0, 160)}`);

  const cRev = await rest(towner, 'customer_reviews', {
    method: 'POST',
    headers: { Prefer: 'return=representation' },
    body: JSON.stringify({ id: crypto.randomUUID(), request_id: req.id, customer_id: ids.cust, craftsman_id: ids.craft, reviewer_id: ids.owner, score: 8, clarity: 8, punctuality: 9, payment_reliability: 8, respect: 9, comment: 'clear brief' })
  });
  check('E2E-10 craftsman rates the customer', cRev.status === 201, `${cRev.status} ${JSON.stringify(cRev.body).slice(0, 180)}`);

  const anonCR = await rest(ANON, 'customer_reviews?select=id');
  check('E2E-11 customer reviews are not public', anonCR.status >= 400 || (Array.isArray(anonCR.body) && anonCR.body.length === 0), `${anonCR.status} rows=${Array.isArray(anonCR.body) ? anonCR.body.length : '?'}`);

  const after = await rest(tcust, `craftsmen?select=rating_score,rating_count&id=eq.${ids.craft}`);
  const score = (after.body || [])[0]?.rating_score;
  const count = (after.body || [])[0]?.rating_count;
  const dbAvg = await sql('select round(avg(score_ten),2) avg, count(*) c from public.reviews where craftsman_id = $1 and is_verified', [ids.craft]);
  check('E2E-12 rating matches server average', Number(score) === Number(dbAvg.rows[0].avg) && Number(count) === Number(dbAvg.rows[0].c), `api=${score}/${count} db=${dbAvg.rows[0].avg}/${dbAvg.rows[0].c}`);

  const pr = await rest(tcust, `profiles?select=customer_rating_score,customer_rating_count&id=eq.${ids.cust}`);
  check('E2E-13 customer rating written back', Number((pr.body || [])[0]?.customer_rating_score) === 8 && Number((pr.body || [])[0]?.customer_rating_count) === 1, JSON.stringify(pr.body));

  const dup = await rest(tcust, 'reviews', {
    method: 'POST',
    headers: { Prefer: 'return=representation' },
    body: JSON.stringify({ id: crypto.randomUUID(), craftsman_id: ids.craft, reviewer_id: ids.cust, score_ten: 5, comment: 'dup', request_id: req.id })
  });
  check('E2E-14 duplicate review on same request rejected', dup.status === 409, `${dup.status} ${JSON.stringify(dup.body).slice(0, 140)}`);

  // After the craftsman posts his own verdict the two are revealed together and
  // both are frozen (022): the customer must not be able to rewrite what he
  // already read.
  const updRevealed = await rest(tcust, `reviews?request_id=eq.${req.id}&reviewer_id=eq.${ids.cust}`, { method: 'PATCH', headers: { Prefer: 'return=representation' }, body: JSON.stringify({ score_ten: 1, comment: 'rewritten after reading his' }) });
  check('E2E-15 revealed review is frozen', updRevealed.status === 200 && Array.isArray(updRevealed.body) && updRevealed.body.length === 0, `${updRevealed.status} rows=${Array.isArray(updRevealed.body) ? updRevealed.body.length : '?'}`);

  // The two parties must resolve each other's display name; the request list
  // showed a raw uuid when this policy was missing.
  const ownerId = ids.owner;
  const custProf = await rest(towner, `profiles?select=id,display_name&id=eq.${ids.cust}`);
  check('E2E-16 craftsman reads the customer profile', custProf.status === 200 && (custProf.body || [])[0]?.display_name === 'E2E Customer', `${custProf.status} ${JSON.stringify(custProf.body)}`);

  const craftProf = await rest(tcust, `profiles?select=id,display_name&id=eq.${ownerId}`);
  check('E2E-17 customer reads the craftsman profile', craftProf.status === 200 && (craftProf.body || [])[0]?.display_name === 'E2E Craftsman', `${craftProf.status} ${JSON.stringify(craftProf.body)}`);

  // ...but a stranger still cannot read either profile.
  const third = await rest(ANON, `profiles?select=id,display_name&id=eq.${ids.cust}`);
  check('E2E-18 a stranger cannot read profiles', third.status >= 400 || (Array.isArray(third.body) && third.body.length === 0), `${third.status} rows=${Array.isArray(third.body) ? third.body.length : '?'}`);

  // Deleting the account must delete the public craftsman profile too: with the
  // old ON DELETE SET NULL the name and phone stayed publicly readable forever.
  const beforeDelete = await rest(ANON, `craftsmen?select=id&id=eq.${ids.craft}`);
  const deleted = await sql('delete from auth.users where id = $1', [ids.owner]);
  const afterDelete = await rest(ANON, `craftsmen?select=id&id=eq.${ids.craft}`);
  const remaining = Number((await sql('select count(*) c from public.craftsmen where id = $1', [ids.craft])).rows[0].c);
  check(
    'E2E-19 deleting the account deletes the public profile',
    deleted.rowCount === 1 &&
      Array.isArray(beforeDelete.body) && beforeDelete.body.length === 1 &&
      Array.isArray(afterDelete.body) && afterDelete.body.length === 0 &&
      remaining === 0,
    `before=${beforeDelete.body.length} after=${afterDelete.body.length} rows=${remaining}`
  );

  console.log('IDS ' + JSON.stringify({ ...ids, request: req.id }));
  dump();
  const failed = results.filter((r) => !r.ok).length;
  console.log(`SUMMARY ${results.length - failed}/${results.length}`);
  process.exit(failed ? 1 : 0);
})().catch((e) => {
  console.error('ERR', e.message);
  dump();
  process.exit(1);
});
