// admin-create-craftsman — operator-only (admin flavor).
//
// Creates, in one server-side call:
//   1. an Auth user with a temporary password (email confirmed),
//   2. its directory row (published) — the handle_new_auth_user trigger
//      builds the public.profiles row from user_metadata first,
//   3. optionally a live sponsored placement (wilaya/national, 7 days).
//
// Why a function and not client signUp: supabase.auth.signUp switches the
// caller's session to the new account, which would sign the operator out
// mid-task. The service-role client below writes without touching anyone's
// session. The caller is authenticated with the anon client and their JWT
// email must be the operator's; the RPC in 032 does the same check for the
// manual-listing path, so both admin powers share one rule.
//
// Body: { name, email, password, phone, whatsapp?, category_key,
//         wilaya_code, commune?, years_experience?, description?,
//         skills_csv?, tier?: "none" | "wilaya" | "national" }
// Returns: { user_id, craftsman_id, listing_id | null }

import { createClient } from "npm:@supabase/supabase-js@2.45.4";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const ANON_KEY = Deno.env.get("SUPABASE_ANON_KEY")!;
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const OPERATOR_EMAIL = "www.toufik.bendjeddah@gmail.com";

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });

Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);

  const authHeader = req.headers.get("Authorization") ?? "";
  if (!authHeader.startsWith("Bearer ")) return json({ error: "unauthorized" }, 401);

  const userClient = createClient(SUPABASE_URL, ANON_KEY, {
    global: { headers: { Authorization: authHeader } },
  });
  const { data: caller, error: callerError } = await userClient.auth.getUser();
  if (callerError || !caller.user) return json({ error: "unauthorized" }, 401);
  if ((caller.user.email ?? "").toLowerCase() !== OPERATOR_EMAIL) {
    return json({ error: "not_operator" }, 403);
  }

  let body: Record<string, unknown>;
  try {
    body = await req.json();
  } catch {
    return json({ error: "invalid_json" }, 400);
  }

  const name = String(body.name ?? "").trim();
  const email = String(body.email ?? "").trim().toLowerCase();
  const password = String(body.password ?? "");
  const phone = String(body.phone ?? "").trim();
  const whatsappRaw = String(body.whatsapp ?? "").trim();
  const categoryKey = String(body.category_key ?? "").trim() || "BUILDER";
  const wilayaCode = String(body.wilaya_code ?? "").trim();
  const commune = String(body.commune ?? "").trim().slice(0, 100);
  const description = String(body.description ?? "").trim().slice(0, 2000);
  const skillsCsv = String(body.skills_csv ?? "").trim().slice(0, 500);
  const yearsRaw = Number(body.years_experience ?? 0);
  const years = Number.isFinite(yearsRaw) ? Math.min(80, Math.max(0, Math.trunc(yearsRaw))) : 0;
  const tierRaw = String(body.tier ?? "none");
  const tier = tierRaw === "wilaya" || tierRaw === "national" ? tierRaw : "none";

  if (name.length < 2 || name.length > 120) return json({ error: "invalid_name" }, 400);
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) return json({ error: "invalid_email" }, 400);
  if (password.length < 8) return json({ error: "password_too_short" }, 400);
  if (phone.length < 8 || phone.length > 30) return json({ error: "invalid_phone" }, 400);
  if (!wilayaCode) return json({ error: "invalid_wilaya" }, 400);

  const admin = createClient(SUPABASE_URL, SERVICE_KEY);

  const { data: created, error: createError } = await admin.auth.admin.createUser({
    email,
    password,
    email_confirm: true,
    user_metadata: {
      user_type: "CRAFTSMAN",
      full_name: name,
      phone,
    },
  });
  if (createError) {
    const msg = String(createError.message ?? "");
    if (msg.toLowerCase().includes("already") && msg.toLowerCase().includes("registered")) {
      return json({ error: "email_exists" }, 409);
    }
    return json({ error: "create_user_failed", detail: msg }, 502);
  }
  const userId = created.user.id;

  const { data: craftsman, error: insertError } = await admin
    .from("craftsmen")
    .insert({
      owner_id: userId,
      name,
      category_key: categoryKey,
      wilaya_code: wilayaCode,
      commune,
      phone,
      whatsapp: whatsappRaw ? whatsappRaw.slice(0, 30) : null,
      description,
      years_experience: years,
      skills_csv: skillsCsv,
      status: "published",
      is_available: true,
    })
    .select("id")
    .single();
  if (insertError || !craftsman) {
    return json({ error: "create_craftsman_failed", detail: String(insertError?.message ?? "") }, 502);
  }

  let listingId: string | null = null;
  if (tier !== "none") {
    const endsAt = new Date(Date.now() + 7 * 24 * 60 * 60 * 1000).toISOString();
    const { data: listing, error: listingError } = await admin
      .from("sponsored_listings")
      .insert({
        craftsman_id: craftsman.id,
        tier,
        wilaya_code: tier === "wilaya" ? wilayaCode : null,
        ends_at: endsAt,
        is_active: true,
        note: "admin_create",
      })
      .select("id")
      .single();
    if (listingError || !listing) {
      return json(
        { error: "create_listing_failed", detail: String(listingError?.message ?? ""), craftsman_id: craftsman.id },
        502,
      );
    }
    listingId = listing.id;
  }

  return json({ user_id: userId, craftsman_id: craftsman.id, listing_id: listingId });
});
