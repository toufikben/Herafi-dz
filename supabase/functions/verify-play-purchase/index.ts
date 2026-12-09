// verify-play-purchase — verifies Play Billing purchases against the
// Google Play Developer API and records the entitlement.
//
// Two call shapes:
//   1. App call (POST with the user's Supabase JWT):
//        { "productId": "pro_monthly", "purchaseToken": "..." }
//      Resolves the caller's craftsman profile, verifies the token with
//      Google, acknowledges it, and writes purchases/subscriptions (or grants
//      a sponsored boost for one-time products).
//   2. RTDN push (POST from Google Pub/Sub, no user JWT):
//        (?token=RTDN_SECRET) { "message": { "data": "<base64>" } }
//      Re-fetches the purchase from Google and reconciles the local row.
//      Refunds land here: the purchase is marked refunded and a boost granted
//      by it is taken down.
//
// Trust model: the client token is evidence, never truth. Every entitlement
// is derived from the state Google returns. Writes use the service role;
// the app-facing tables have no client-write policies at all.

import { createClient, SupabaseClient } from "npm:@supabase/supabase-js@2.45.4";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const ANON_KEY = Deno.env.get("SUPABASE_ANON_KEY")!;
const SA_JSON = Deno.env.get("GOOGLE_SERVICE_ACCOUNT_JSON") ?? "";
const PACKAGE_NAME = Deno.env.get("PLAY_PACKAGE_NAME") ?? "com.aistudio.algeriacraftsmen.dzmprq";
const RTDN_SECRET = Deno.env.get("RTDN_SECRET") ?? "";

const PRODUCTS: Record<string, { kind: "subscription" | "one_time"; tier?: "wilaya" | "national" }> = {
  pro_monthly: { kind: "subscription" },
  pro_annual: { kind: "subscription" },
  boost_wilaya: { kind: "one_time", tier: "wilaya" },
  boost_national: { kind: "one_time", tier: "national" },
};

const BOOST_DAYS = 7;

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });

function b64url(bytes: Uint8Array): string {
  let s = "";
  for (const b of bytes) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function pemToDer(pem: string): ArrayBuffer {
  const b64 = pem.replace(/-----BEGIN [^-]+-----/g, "").replace(/-----END [^-]+-----/g, "").replace(/\s+/g, "");
  const bin = atob(b64);
  const buf = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) buf[i] = bin.charCodeAt(i);
  return buf.buffer;
}

async function googleAccessToken(): Promise<string> {
  if (!SA_JSON) throw new Error("GOOGLE_SERVICE_ACCOUNT_JSON not configured");
  const sa = JSON.parse(SA_JSON);
  const now = Math.floor(Date.now() / 1000);
  const enc = (o: unknown) => b64url(new TextEncoder().encode(JSON.stringify(o)));
  const unsigned = `${enc({ alg: "RS256", typ: "JWT" })}.${enc({
    iss: sa.client_email,
    scope: "https://www.googleapis.com/auth/androidpublisher",
    aud: "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 3600,
  })}`;
  const key = await crypto.subtle.importKey(
    "pkcs8",
    pemToDer(sa.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const sig = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(unsigned));
  const res = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body:
      "grant_type=" + encodeURIComponent("urn:ietf:params:oauth:grant-type:jwt-bearer") +
      "&assertion=" + `${unsigned}.${b64url(new Uint8Array(sig))}`,
  });
  const data = await res.json();
  if (!data.access_token) throw new Error(`google token exchange failed: ${JSON.stringify(data)}`);
  return data.access_token;
}

type PlaySubscription = {
  startTimeMillis: string;
  expiryTimeMillis: string;
  autoRenewing: boolean;
  paymentState?: number;
  acknowledgementState?: number;
  orderId?: string;
  cancelReason?: number | null;
};

type PlayProduct = {
  purchaseState: number; // 0 purchased, 1 canceled
  purchaseTimeMillis: string;
  orderId?: string;
  acknowledgementState?: number;
};

async function playGet(path: string, accessToken: string): Promise<Response> {
  const res = await fetch(`https://androidpublisher.googleapis.com/androidpublisher/v3/applications/${PACKAGE_NAME}${path}`, {
    headers: { authorization: `Bearer ${accessToken}` },
  });
  return res;
}

async function playAcknowledgeSubscription(productId: string, token: string, accessToken: string) {
  await fetch(
    `https://androidpublisher.googleapis.com/androidpublisher/v3/applications/${PACKAGE_NAME}/purchases/subscriptions/${productId}/tokens/${token}:acknowledge`,
    { method: "POST", headers: { authorization: `Bearer ${accessToken}`, "content-type": "application/json" }, body: "{}" },
  );
}

async function playAcknowledgeProduct(productId: string, token: string, accessToken: string) {
  await fetch(
    `https://androidpublisher.googleapis.com/androidpublisher/v3/applications/${PACKAGE_NAME}/purchases/products/${productId}/tokens/${token}:acknowledge`,
    { method: "POST", headers: { authorization: `Bearer ${accessToken}`, "content-type": "application/json" }, body: "{}" },
  );
}

const service: SupabaseClient = createClient(SUPABASE_URL, SERVICE_KEY, {
  auth: { persistSession: false, autoRefreshToken: false },
});

function subStatusFrom(s: PlaySubscription): "active" | "canceled" | "expired" {
  const expires = Number(s.expiryTimeMillis ?? 0);
  if (expires <= Date.now()) return "expired";
  return s.autoRenewing ? "active" : "canceled";
}

/** Upsert the purchase row; returns the row id, or null if it already existed. */
async function upsertPurchase(row: Record<string, unknown>): Promise<{ id: string; created: boolean } | null> {
  // Try insert-then-on-conflict semantics through PostgREST: first read.
  const { data: existing } = await service
    .from("purchases")
    .select("id")
    .eq("purchase_token", row.purchase_token as string)
    .maybeSingle();
  if (existing) return { id: existing.id, created: false };
  const { data, error } = await service.from("purchases").insert(row).select("id").single();
  if (error) {
    // Concurrent verifier won the race; treat as existing.
    const { data: again } = await service
      .from("purchases").select("id").eq("purchase_token", row.purchase_token as string).maybeSingle();
    return again ? { id: again.id, created: false } : null;
  }
  return { id: data.id, created: true };
}

async function handleAppVerify(req: Request): Promise<Response> {
  const auth = req.headers.get("authorization") ?? "";
  const jwt = auth.replace(/^Bearer\s+/i, "").trim();
  if (!jwt) return json({ error: "missing_auth" }, 401);

  const userClient = createClient(SUPABASE_URL, ANON_KEY, { global: { headers: { Authorization: `Bearer ${jwt}` } } });
  const { data: userData, error: userErr } = await userClient.auth.getUser();
  if (userErr || !userData?.user) return json({ error: "invalid_token" }, 401);

  let body: { productId?: string; purchaseToken?: string };
  try {
    body = await req.json();
  } catch {
    return json({ error: "bad_body" }, 400);
  }
  const { productId, purchaseToken } = body;
  const product = productId ? PRODUCTS[productId] : undefined;
  if (!product || !purchaseToken) return json({ error: "unknown_product" }, 400);

  // The purchase belongs to whoever owns the craftsman profile making the call.
  const { data: craftsman } = await service
    .from("craftsmen")
    .select("id, wilaya_code")
    .eq("owner_id", userData.user.id)
    .maybeSingle();
  if (!craftsman) return json({ error: "no_craftsman_profile" }, 409);

  const accessToken = await googleAccessToken();

  if (product.kind === "subscription") {
    const res = await playGet(`/purchases/subscriptions/${productId}/tokens/${purchaseToken}`, accessToken);
    if (!res.ok) return json({ error: "play_api", status: res.status }, 502);
    const sub = (await res.json()) as PlaySubscription;
    if (sub.paymentState === 0) return json({ ok: false, pending: true }, 202);

    const status = subStatusFrom(sub);
    const upserted = await upsertPurchase({
      craftsman_id: craftsman.id,
      product_id: productId,
      purchase_token: purchaseToken,
      order_id: sub.orderId ?? null,
      payload: sub,
      status: "active",
      acknowledged_at: sub.acknowledgementState === 1 ? new Date().toISOString() : null,
    });
    if (!upserted) return json({ error: "purchase_write_failed" }, 500);

    const { error: subErr } = await service.from("subscriptions").upsert(
      {
        craftsman_id: craftsman.id,
        product_id: productId,
        status,
        started_at: new Date(Number(sub.startTimeMillis)).toISOString(),
        expires_at: new Date(Number(sub.expiryTimeMillis)).toISOString(),
        auto_renew: !!sub.autoRenewing,
        store_token: purchaseToken,
        updated_at: new Date().toISOString(),
      },
      { onConflict: "craftsman_id" },
    );
    if (subErr) return json({ error: "subscription_write_failed", detail: subErr.message }, 500);

    if (sub.acknowledgementState === 0) await playAcknowledgeSubscription(productId!, purchaseToken, accessToken);

    return json({ ok: true, kind: "subscription", status, expiresAt: new Date(Number(sub.expiryTimeMillis)).toISOString() });
  }

  // One-time boost.
  const res = await playGet(`/purchases/products/${productId}/tokens/${purchaseToken}`, accessToken);
  if (!res.ok) return json({ error: "play_api", status: res.status }, 502);
  const bought = (await res.json()) as PlayProduct;
  if (bought.purchaseState !== 0) return json({ error: "purchase_not_completed" }, 409);

  const upserted = await upsertPurchase({
    craftsman_id: craftsman.id,
    product_id: productId,
    purchase_token: purchaseToken,
    order_id: bought.orderId ?? null,
    payload: bought,
    status: "active",
    acknowledged_at: bought.acknowledgementState === 1 ? new Date().toISOString() : null,
  });
  if (!upserted) return json({ error: "purchase_write_failed" }, 500);

  const { data: existingGrant } = await service
    .from("purchases").select("granted_at").eq("id", upserted.id).maybeSingle();
  if (existingGrant?.granted_at) {
    return json({ ok: true, kind: "one_time", duplicate: true });
  }

  const starts = new Date();
  const ends = new Date(starts.getTime() + BOOST_DAYS * 24 * 3600 * 1000);
  const wilaya = product.tier === "wilaya" ? (craftsman.wilaya_code as string | null) : null;
  if (product.tier === "wilaya" && !wilaya) return json({ error: "missing_wilaya" }, 409);

  const { error: adErr } = await service.from("sponsored_listings").insert({
    craftsman_id: craftsman.id,
    tier: product.tier,
    wilaya_code: wilaya,
    starts_at: starts.toISOString(),
    ends_at: ends.toISOString(),
    note: `play:${bought.orderId ?? upserted.id}`,
    purchase_id: upserted.id,
  });
  if (adErr) return json({ error: "boost_grant_failed", detail: adErr.message }, 500);

  await service.from("purchases").update({ granted_at: new Date().toISOString() }).eq("id", upserted.id);
  if (bought.acknowledgementState === 0) await playAcknowledgeProduct(productId!, purchaseToken, accessToken);

  return json({ ok: true, kind: "one_time", endsAt: ends.toISOString() });
}

async function handleRtdn(req: Request): Promise<Response> {
  const url = new URL(req.url);
  if (!RTDN_SECRET || url.searchParams.get("token") !== RTDN_SECRET) {
    return json({ error: "forbidden" }, 403);
  }
  const body = await req.json().catch(() => null);
  const dataB64 = body?.message?.data;
  if (!dataB64) return json({ ok: true, note: "not a notification" });

  const decoded = JSON.parse(atob(dataB64.replace(/-/g, "+").replace(/_/g, "/")));
  const pkg: string | undefined = decoded?.packageName;
  if (pkg && pkg !== PACKAGE_NAME) return json({ ok: true, note: "foreign package" });

  const accessToken = await googleAccessToken().catch(() => null);
  if (!accessToken) return json({ error: "google_auth_failed" }, 500);

  const subNote = decoded?.subscriptionNotification;
  if (subNote?.purchaseToken) {
    const token: string = subNote.purchaseToken;
    const productId: string = subNote.subscriptionId ?? "pro_monthly";
    const res = await playGet(`/purchases/subscriptions/${productId}/tokens/${token}`, accessToken);
    if (res.ok) {
      const sub = (await res.json()) as PlaySubscription;
      const expires = Number(sub.expiryTimeMillis ?? 0);
      const notif = subNote.notificationType as number;
      let status = subStatusFrom(sub);
      if (notif === 3 || notif === 12 || notif === 13) status = notif === 3 ? "canceled" : "expired";
      await service
        .from("subscriptions")
        .update({
          status,
          expires_at: expires ? new Date(expires).toISOString() : null,
          auto_renew: !!sub.autoRenewing,
          store_token: token,
          updated_at: new Date().toISOString(),
        })
        .eq("store_token", token);
      await service
        .from("purchases")
        .update({ status: notif === 12 || notif === 13 ? "refunded" : "active", updated_at: new Date().toISOString() })
        .eq("purchase_token", token);
      if (sub.acknowledgementState === 0) await playAcknowledgeSubscription(productId, token, accessToken);
    }
    return json({ ok: true });
  }

  const oneTime = decoded?.oneTimeProductNotification;
  if (oneTime?.purchaseToken) {
    const token: string = oneTime.purchaseToken;
    // notificationType 2 = canceled (refunded). Refund the purchase and kill its placement.
    if (oneTime.notificationType === 2) {
      const { data: row } = await service
        .from("purchases").select("id").eq("purchase_token", token).maybeSingle();
      if (row) {
        await service.from("purchases").update({ status: "refunded", updated_at: new Date().toISOString() }).eq("id", row.id);
        await service.from("sponsored_listings").update({ is_active: false }).eq("purchase_id", row.id);
      }
    }
    return json({ ok: true });
  }

  return json({ ok: true, note: "unhandled notification type" });
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  try {
    const body = await req.clone().json().catch(() => null);
    if (body && (body.message !== undefined || body.testNotification !== undefined)) {
      return await handleRtdn(req);
    }
    return await handleAppVerify(req);
  } catch (e) {
    console.error("verify-play-purchase failed", e);
    return json({ error: "internal" }, 500);
  }
});
