import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "https://esm.sh/@supabase/supabase-js@2.57.0";

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const reply = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json" } });

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return reply(405, { error: "method_not_allowed" });
  const authorization = req.headers.get("Authorization");
  if (!authorization) return reply(401, { error: "missing_authorization" });
  const url = Deno.env.get("SUPABASE_URL");
  const anon = Deno.env.get("SUPABASE_ANON_KEY");
  if (!url || !anon) return reply(500, { error: "server_not_configured" });

  const client = createClient(url, anon, {
    global: { headers: { Authorization: authorization } },
    auth: { persistSession: false },
  });
  const { data: authData, error: authError } = await client.auth.getUser();
  if (authError || !authData.user) return reply(401, { error: "invalid_session" });

  const me = authData.user.id;
  try {
    const body = await req.json();
    const action = String(body.action ?? "");

    if (action === "list") {
      const { data: notices, error } = await client.from("system_notifications")
        .select("id,title,body,category,action_uri,created_at,recipient_id")
        .or("recipient_id.is.null,recipient_id.eq." + me)
        .order("created_at", { ascending: false }).limit(60);
      if (error) throw error;
      const ids = (notices ?? []).map((notice: { id: string }) => notice.id);
      const { data: receipts, error: receiptError } = ids.length
        ? await client.from("system_notification_reads").select("notification_id")
          .eq("user_id", me).in("notification_id", ids)
        : { data: [], error: null };
      if (receiptError) throw receiptError;
      const readIds = new Set((receipts ?? []).map((row: { notification_id: string }) => row.notification_id));
      return reply(200, { notifications: (notices ?? []).map((notice: Record<string, unknown>) => ({
        ...notice, is_read: readIds.has(String(notice.id)),
      })) });
    }

    if (action === "mark_read") {
      const notificationId = String(body.notification_id ?? "");
      if (!notificationId) return reply(400, { error: "notification_id_required" });
      const { error } = await client.from("system_notification_reads").upsert({
        notification_id: notificationId,
        user_id: me,
      }, { onConflict: "notification_id,user_id", ignoreDuplicates: true });
      if (error) throw error;
      return reply(200, { marked_read: true });
    }

    if (action === "publish") {
      const role = String(authData.user.app_metadata?.role ?? "");
      if (role !== "moderator" && role !== "admin") return reply(403, { error: "moderator_access_required" });
      const title = String(body.title ?? "").trim().slice(0, 120);
      const message = String(body.body ?? "").trim().slice(0, 2000);
      const category = String(body.category ?? "system");
      const recipientId = String(body.recipient_id ?? "").trim() || null;
      const actionUri = String(body.action_uri ?? "").trim().slice(0, 300) || null;
      if (!title || !message) return reply(400, { error: "title_and_body_required" });
      if (!["system", "safety", "maintenance", "feature", "policy"].includes(category)) {
        return reply(400, { error: "invalid_category" });
      }
      const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
      if (!serviceKey) return reply(500, { error: "server_not_configured" });
      const admin = createClient(url, serviceKey, { auth: { persistSession: false } });
      const { data, error } = await admin.from("system_notifications").insert({
        recipient_id: recipientId,
        title,
        body: message,
        category,
        action_uri: actionUri,
        published_by: me,
      }).select("id,title,body,category,created_at").single();
      if (error) throw error;
      return reply(200, { notification: data });
    }

    return reply(400, { error: "unknown_action" });
  } catch (error) {
    console.error("system-notifications failed", error);
    return reply(500, { error: error instanceof Error ? error.message : "request_failed" });
  }
});
