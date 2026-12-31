import { SignJWT, importPKCS8 } from "npm:jose@5.9.6";

type PushPayload = {
  title: string;
  body: string;
  data: Record<string, string>;
};

let cachedAccessToken: { value: string; expiresAt: number } | null = null;

async function getFcmAccessToken(account: Record<string, unknown>): Promise<string> {
  if (cachedAccessToken && cachedAccessToken.expiresAt > Date.now() + 60_000) {
    return cachedAccessToken.value;
  }
  const key = await importPKCS8(String(account.private_key).replace(/\\n/g, "\n"), "RS256");
  const assertion = await new SignJWT({ scope: "https://www.googleapis.com/auth/firebase.messaging" })
    .setProtectedHeader({ alg: "RS256", typ: "JWT" })
    .setIssuer(String(account.client_email))
    .setSubject(String(account.client_email))
    .setAudience("https://oauth2.googleapis.com/token")
    .setIssuedAt()
    .setExpirationTime("1h")
    .sign(key);
  const response = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }),
  });
  if (!response.ok) throw new Error("FCM OAuth token exchange failed: " + response.status);
  const result = await response.json();
  const token = String(result.access_token ?? "");
  if (!token) throw new Error("FCM OAuth response did not contain an access token");
  cachedAccessToken = { value: token, expiresAt: Date.now() + Math.min(Number(result.expires_in ?? 3600), 3500) * 1000 };
  return token;
}

export async function sendLivePush(
  admin: any,
  recipientIds: string[],
  payload: PushPayload,
): Promise<void> {
  const raw = Deno.env.get("FCM_SERVICE_ACCOUNT_JSON");
  if (!raw || recipientIds.length === 0) return;
  try {
    const account = JSON.parse(raw) as Record<string, unknown>;
    const projectId = String(account.project_id ?? "").trim();
    if (!projectId) throw new Error("FCM service account is missing project_id");
    const uniqueRecipients = [...new Set(recipientIds.filter(Boolean))];
    if (!uniqueRecipients.length) return;
    const eventType = String(payload.data.type ?? "").replace(/^live_/, "");
    const preferenceColumn = ({
      creator_live: "creator_live",
      guest_request: "guest_request",
      guest_approved: "guest_approved",
      guest_rejected: "guest_approved",
      guest_removed: "guest_approved",
      moderator_added: "moderator_added",
      replay_ready: "replay_ready",
      live_reminder: "live_reminder",
      live_mention: "live_mention",
      stream_scheduled: "stream_scheduled",
    } as Record<string, string>)[eventType];
    const { data: preferences, error: preferenceError } = await admin
      .from("live_notification_preferences").select("*").in("user_id", uniqueRecipients);
    if (preferenceError) throw preferenceError;
    const byUser = new Map<string, Record<string, unknown>>();
    for (const row of preferences ?? []) {
      byUser.set(String(row.user_id), row as Record<string, unknown>);
    }
    const eligible = uniqueRecipients.filter((id) => {
      const preference = byUser.get(id);
      return preference?.push_enabled !== false &&
        (!preferenceColumn || preference?.[preferenceColumn] !== false);
    });
    if (!eligible.length) return;
    const { data: devices, error } = await admin.from("device_push_tokens")
      .select("token,user_id").in("user_id", eligible);
    if (error) throw error;
    if (!devices?.length) return;
    const accessToken = await getFcmAccessToken(account);
    await Promise.all(devices.map(async (device: { token: string }) => {
      const response = await fetch(
        `https://fcm.googleapis.com/v1/projects/${encodeURIComponent(projectId)}/messages:send`,
        {
          method: "POST",
          headers: {
            Authorization: "Bearer " + accessToken,
            "Content-Type": "application/json",
          },
          body: JSON.stringify({
            message: {
              token: device.token,
              notification: { title: payload.title, body: payload.body },
              data: payload.data,
              android: {
                priority: "HIGH",
                notification: { channel_id: "sephloop_messages" },
              },
            },
          }),
        },
      );
      if (!response.ok) {
        const failure = await response.text();
        console.warn("Live FCM delivery failed", response.status, failure.slice(0, 300));
        if (response.status === 404 || failure.includes("UNREGISTERED")) {
          const { error: deleteError } = await admin.from("device_push_tokens")
            .delete().eq("token", device.token);
          if (deleteError) console.warn("Could not remove invalid FCM token", deleteError);
        }
      }
    }));
  } catch (error) {
    // Push is best-effort. The durable live_notifications row remains available.
    console.warn("Live FCM push skipped/failed", error);
  }
}
