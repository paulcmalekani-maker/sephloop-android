import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "https://esm.sh/@supabase/supabase-js@2.57.0";
import { SignJWT, importPKCS8 } from "npm:jose@5.9.6";

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const reply = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json" } });


async function sendConversationPush(client: ReturnType<typeof createClient>, conversationId: string, senderId: string, messageText: string) {
  const raw = Deno.env.get("FCM_SERVICE_ACCOUNT_JSON");
  if (!raw) return;
  try {
    const account = JSON.parse(raw);
    const key = await importPKCS8(String(account.private_key).replace(/\\n/g, "\n"), "RS256");
    const assertion = await new SignJWT({ scope: "https://www.googleapis.com/auth/firebase.messaging" })
      .setProtectedHeader({ alg: "RS256", typ: "JWT" })
      .setIssuer(account.client_email).setSubject(account.client_email)
      .setAudience("https://oauth2.googleapis.com/token")
      .setIssuedAt().setExpirationTime("1h").sign(key);
    const tokenResponse = await fetch("https://oauth2.googleapis.com/token", {
      method: "POST", headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion })
    });
    if (!tokenResponse.ok) throw new Error("Google OAuth token exchange failed: " + tokenResponse.status);
    const oauth = await tokenResponse.json();
    const { data: conversation } = await client.from("dm_conversations")
      .select("conversation_type,participant_low,participant_high,group_name")
      .eq("id", conversationId).maybeSingle();
    if (!conversation) return;
    let recipientIds: string[] = [];
    if (conversation.conversation_type === "group") {
      const { data } = await client.from("dm_conversation_members").select("user_id").eq("conversation_id", conversationId).neq("user_id", senderId);
      recipientIds = (data ?? []).map((row: { user_id: string }) => row.user_id);
    } else {
      recipientIds = [conversation.participant_low, conversation.participant_high].filter((id): id is string => !!id && id !== senderId);
    }
    if (!recipientIds.length) return;
    const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
    const supabaseUrl = Deno.env.get("SUPABASE_URL");
    if (!serviceRoleKey || !supabaseUrl) throw new Error("Supabase server credentials are unavailable.");
    const admin = createClient(supabaseUrl, serviceRoleKey, { auth: { persistSession: false } });
    const { data: mutedRows } = await admin.from("dm_conversation_settings")
      .select("user_id").eq("conversation_id", conversationId).eq("is_muted", true).in("user_id", recipientIds);
    const mutedUsers = new Set((mutedRows ?? []).map((row: { user_id: string }) => row.user_id));
    const notifyIds = recipientIds.filter((id) => !mutedUsers.has(id));
    if (!notifyIds.length) return;
    const { data: devices } = await admin.from("device_push_tokens").select("token,user_id").in("user_id", notifyIds);
    const { data: sender } = await client.from("profiles").select("username,display_name").eq("id", senderId).maybeSingle();
    const title = conversation.conversation_type === "group"
      ? String(conversation.group_name ?? "Group message")
      : String(sender?.display_name ?? sender?.username ?? "New message");
    const preview = messageText.slice(0, 160) || "Sent you an attachment";
    await Promise.all((devices ?? []).map(async (device: { token: string; user_id: string }) => {
      const response = await fetch(`https://fcm.googleapis.com/v1/projects/${account.project_id}/messages:send`, {
        method: "POST",
        headers: { Authorization: "Bearer " + oauth.access_token, "Content-Type": "application/json" },
        body: JSON.stringify({ message: {
          token: device.token,
          notification: { title, body: preview },
          data: { title, body: preview, conversation_id: conversationId, sender_id: senderId },
          android: { priority: "HIGH", notification: { channel_id: "sephloop_messages" } }
        } })
      });
      if (!response.ok) {
        const failure = await response.text();
        console.warn("FCM delivery failed", response.status, failure.slice(0, 300));
        if (response.status === 404 || failure.includes("UNREGISTERED")) {
          await admin.from("device_push_tokens").delete().eq("token", device.token);
        }
      }
    }));
  } catch (error) {
    console.warn("FCM push skipped/failed", error);
  }
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return reply(405, { error: "method_not_allowed" });
  const authorization = req.headers.get("Authorization");
  if (!authorization) return reply(401, { error: "missing_authorization" });
  const url = Deno.env.get("SUPABASE_URL");
  const anon = Deno.env.get("SUPABASE_ANON_KEY");
  if (!url || !anon) return reply(500, { error: "server_not_configured" });
  const client = createClient(url, anon, { global: { headers: { Authorization: authorization } }, auth: { persistSession: false } });
  const { data: authData, error: authError } = await client.auth.getUser();
  const user = authData.user;
  if (authError || !user) return reply(401, { error: "invalid_session" });
  try {
    const body = await req.json();
    const action = String(body.action ?? "");
    const me = user.id;

    if (action === "register_device_token") {
      const token = String(body.token ?? "").trim();
      const platform = String(body.platform ?? "android");
      if (token.length < 40 || token.length > 4096 || platform !== "android") {
        return reply(400, { error: "invalid_device_token" });
      }
      const { error } = await client.from("device_push_tokens").upsert({
        token, user_id: me, platform, updated_at: new Date().toISOString()
      }, { onConflict: "token" });
      if (error) throw error;
      return reply(200, { registered: true });
    }

    if (action === "unregister_device_token") {
      const token = String(body.token ?? "").trim();
      if (!token) return reply(400, { error: "device_token_required" });
      const { error } = await client.from("device_push_tokens").delete().eq("token", token).eq("user_id", me);
      if (error) throw error;
      return reply(200, { unregistered: true });
    }

    if (action === "create_group") {
      const name = String(body.name ?? "").trim().slice(0, 60);
      const memberIds = Array.isArray(body.member_ids) ? body.member_ids.map(String) : [];
      const { data, error } = await client.rpc("create_group_conversation", { p_name: name, p_member_ids: [...new Set([me, ...memberIds])] });
      if (error) throw error;
      return reply(200, { conversation_id: data });
    }
    if (action === "group_details") {
      const conversationId = String(body.conversation_id ?? "");
      const { data: group, error: groupError } = await client.from("dm_conversations")
        .select("id,group_name,group_avatar_path,conversation_type").eq("id", conversationId)
        .eq("conversation_type", "group").maybeSingle();
      if (groupError) throw groupError;
      if (!group) return reply(404, { error: "group_not_found" });
      const { data: memberships, error: memberError } = await client.from("dm_conversation_members")
        .select("user_id,role,joined_at").eq("conversation_id", conversationId).order("joined_at");
      if (memberError) throw memberError;
      const avatar = group.group_avatar_path
        ? await client.storage.from("dm-group-media").createSignedUrl(group.group_avatar_path, 3600)
        : { data: null, error: null };
      if (avatar.error) throw avatar.error;
      const ids = (memberships ?? []).map((m: { user_id: string }) => m.user_id);
      const { data: profiles, error: profileError } = ids.length
        ? await client.from("profiles").select("id,username,display_name,avatar_url").in("id", ids)
        : { data: [], error: null };
      if (profileError) throw profileError;
      const byId = new Map((profiles ?? []).map((p: Record<string, unknown>) => [String(p.id), p]));
      return reply(200, { group: { ...group, group_avatar_url: avatar.data?.signedUrl ?? null }, members: (memberships ?? []).map((m: Record<string, unknown>) => ({
        ...m, profile: byId.get(String(m.user_id)) ?? null
      })) });
    }
    if (action === "set_group_avatar") {
      const conversationId = String(body.conversation_id ?? "");
      const path = String(body.media_path ?? "");
      if (!path.startsWith(conversationId + "/") || path.split("/").length !== 2) {
        return reply(400, { error: "invalid_group_avatar_path" });
      }
      const { data, error } = await client.from("dm_conversations")
        .update({ group_avatar_path: path }).eq("id", conversationId)
        .eq("conversation_type", "group").select("id").maybeSingle();
      if (error) throw error;
      if (!data) return reply(403, { error: "group_admin_required" });
      const { data: signed, error: signError } = await client.storage.from("dm-group-media").createSignedUrl(path, 3600);
      if (signError) throw signError;
      return reply(200, { avatar_url: signed.signedUrl });
    }

    if (action === "rename_group") {
      const conversationId = String(body.conversation_id ?? "");
      const name = String(body.name ?? "").trim();
      if (name.length < 1 || name.length > 60) return reply(400, { error: "group_name_must_be_1_to_60_characters" });
      const { data, error } = await client.from("dm_conversations").update({ group_name: name })
        .eq("id", conversationId).eq("conversation_type", "group").select("id,group_name").maybeSingle();
      if (error) throw error;
      if (!data) return reply(403, { error: "group_admin_required" });
      return reply(200, { group: data });
    }
    if (action === "add_group_member") {
      const conversationId = String(body.conversation_id ?? "");
      const memberId = String(body.member_id ?? "");
      if (!memberId || memberId === me) return reply(400, { error: "invalid_member" });
      const { data: existing, error: existingError } = await client.from("dm_conversation_members")
        .select("user_id").eq("conversation_id", conversationId).eq("user_id", memberId).maybeSingle();
      if (existingError) throw existingError;
      if (existing) return reply(200, { added: false, already_member: true });
      const { count, error: countError } = await client.from("dm_conversation_members")
        .select("user_id", { count: "exact", head: true }).eq("conversation_id", conversationId);
      if (countError) throw countError;
      if ((count ?? 0) >= 50) return reply(400, { error: "group_is_full" });
      const { error } = await client.from("dm_conversation_members").insert({
        conversation_id: conversationId, user_id: memberId, role: "member"
      });
      if (error) throw error;
      return reply(200, { added: true });
    }
    if (action === "remove_group_member") {
      const conversationId = String(body.conversation_id ?? "");
      const memberId = String(body.member_id ?? "");
      if (!memberId) return reply(400, { error: "member_required" });
      const { data, error } = await client.from("dm_conversation_members").delete()
        .eq("conversation_id", conversationId).eq("user_id", memberId).select("user_id").maybeSingle();
      if (error) throw error;
      if (!data) return reply(403, { error: "cannot_remove_member" });
      return reply(200, { removed: true });
    }

    if (action === "start") {
      const recipient = String(body.recipient_id ?? "");
      const { data, error } = await client.rpc("start_direct_conversation", { p_recipient_id: recipient });
      if (error) throw error;
      return reply(200, { conversation_id: data });
    }

    if (action === "search_creators") {
      const query = String(body.query ?? "").trim().slice(0, 50);
      if (!query) return reply(200, { creators: [] });
      const { data, error } = await client.from("profiles")
        .select("id,username,display_name,avatar_url,is_private")
        .neq("id", me).ilike("username", "%" + query + "%").limit(25);
      if (error) throw error;
      return reply(200, { creators: data ?? [] });
    }

    if (action === "stories") {
      const { data: follows, error: followError } = await client.from("follows").select("following_id").eq("follower_id", me);
      if (followError) throw followError;
      const ids = [...new Set([me, ...(follows ?? []).map((f: { following_id: string }) => f.following_id)])];
      const { data, error } = await client.from("creator_stories")
        .select("id,user_id,media_url,storage_key,caption,media_type,created_at,expires_at")
        .in("user_id", ids).gt("expires_at", new Date().toISOString())
        .order("created_at", { ascending: false }).limit(60);
      if (error) throw error;
      const profileIds = [...new Set((data ?? []).map((s: { user_id: string }) => s.user_id))];
      const { data: profiles, error: profileError } = profileIds.length
        ? await client.from("profiles").select("id,username,display_name,avatar_url").in("id", profileIds)
        : { data: [], error: null };
      if (profileError) throw profileError;
      const byId = new Map((profiles ?? []).map((p: Record<string, unknown>) => [String(p.id), p]));
      const storyIds = (data ?? []).map((story: { id: string }) => story.id);
      const { data: viewedRows, error: viewsError } = storyIds.length
        ? await client.from("creator_story_views").select("story_id").eq("viewer_id", me).in("story_id", storyIds)
        : { data: [], error: null };
      if (viewsError) throw viewsError;
      const viewed = new Set((viewedRows ?? []).map((row: { story_id: string }) => row.story_id));
      const stories = await Promise.all((data ?? []).map(async (story: Record<string, unknown>) => {
        let mediaUrl = String(story.media_url ?? "");
        const storageKey = String(story.storage_key ?? "");
        if (storageKey) {
          const { data: signed, error: signError } = await client.storage
            .from("story-media").createSignedUrl(storageKey, 3600);
          if (signError) throw signError;
          mediaUrl = signed.signedUrl;
        }
        return {
          ...story,
          media_url: mediaUrl,
          is_seen: viewed.has(String(story.id)),
          creator: byId.get(String(story.user_id)) ?? null
        };
      }));
      return reply(200, { stories });
    }

    if (action === "list_conversations") {
      const { data: conversations, error } = await client.from("dm_conversations").select("*")
        .or("participant_low.eq." + me + ",participant_high.eq." + me)
        .neq("status", "rejected").order("last_message_at", { ascending: false, nullsFirst: false }).limit(100);
      if (error) throw error;
      const visible = [];
      for (const conversation of conversations ?? []) {
        const { data: setting } = await client.from("dm_conversation_settings").select("*")
          .eq("conversation_id", conversation.id).eq("user_id", me).maybeSingle();
        if (setting?.is_hidden) continue;
        const otherId = conversation.participant_low === me ? conversation.participant_high : conversation.participant_low;
        const { data: profile } = await client.from("profiles").select("id,username,display_name,avatar_url")
          .eq("id", otherId).maybeSingle();
        const { data: latest } = await client.from("dm_messages").select("id,body,sender_id,created_at,read_at,message_type")
          .eq("conversation_id", conversation.id).order("created_at", { ascending: false }).limit(1);
        const { count } = await client.from("dm_messages").select("id", { count: "exact", head: true })
          .eq("conversation_id", conversation.id).neq("sender_id", me).is("read_at", null);
        visible.push({ ...conversation, other_profile: profile, latest_message: latest?.[0] ?? null,
          unread_count: count ?? 0, settings: setting ?? { is_pinned: false, is_muted: false, is_hidden: false } });
      }
      const { data: memberships, error: membershipError } = await client.from("dm_conversation_members").select("conversation_id").eq("user_id", me);
      if (membershipError) throw membershipError;
      const groupIds = (memberships ?? []).map((m: { conversation_id: string }) => m.conversation_id);
      if (groupIds.length) {
        const { data: groups, error: groupError } = await client.from("dm_conversations").select("*").in("id", groupIds).eq("conversation_type", "group").neq("status", "rejected");
        if (groupError) throw groupError;
        for (const group of groups ?? []) {
          const { data: setting } = await client.from("dm_conversation_settings").select("*").eq("conversation_id", group.id).eq("user_id", me).maybeSingle();
          if (setting?.is_hidden) continue;
          const { data: latest } = await client.from("dm_messages").select("id,body,sender_id,created_at,read_at,message_type").eq("conversation_id", group.id).order("created_at", { ascending: false }).limit(1);
          const { count } = await client.from("dm_messages").select("id", { count: "exact", head: true }).eq("conversation_id", group.id).neq("sender_id", me).is("read_at", null);
          visible.push({ ...group, other_profile: { id: group.id, username: group.group_name, display_name: group.group_name, avatar_url: null }, latest_message: latest?.[0] ?? null, unread_count: count ?? 0, settings: setting ?? { is_pinned: false, is_muted: false, is_hidden: false } });
        }
      }
      visible.sort((a: Record<string, unknown>, b: Record<string, unknown>) =>
        Number(Boolean((b.settings as Record<string, unknown>)?.is_pinned)) - Number(Boolean((a.settings as Record<string, unknown>)?.is_pinned)));
      return reply(200, { conversations: visible });
    }

    if (action === "messages") {
      const conversationId = String(body.conversation_id ?? "");
      const { data, error } = await client.from("dm_messages")
        .select("id,conversation_id,sender_id,body,created_at,read_at,message_type,media_path,media_mime,media_name,media_duration_ms")
        .eq("conversation_id", conversationId).order("created_at", { ascending: true }).limit(300);
      if (error) throw error;
      const withMedia = await Promise.all((data ?? []).map(async (message) => {
        if (!message.media_path) return message;
        const { data: signed, error: signError } = await client.storage.from("dm-media").createSignedUrl(message.media_path, 3600);
        if (signError) throw signError;
        return { ...message, media_url: signed.signedUrl };
      }));
      await client.from("dm_messages").update({ read_at: new Date().toISOString() })
        .eq("conversation_id", conversationId).neq("sender_id", me).is("read_at", null);
      await client.from("dm_conversation_settings").upsert({
        conversation_id: conversationId, user_id: me, last_read_at: new Date().toISOString()
      }, { onConflict: "conversation_id,user_id", ignoreDuplicates: false });
      return reply(200, { messages: withMedia });
    }

    if (action === "send") {
      const conversationId = String(body.conversation_id ?? "");
      const text = String(body.body ?? "").trim();
      if (!text || text.length > 4000) return reply(400, { error: "message_must_be_1_to_4000_characters" });
      const { data, error } = await client.from("dm_messages").insert({
        conversation_id: conversationId, sender_id: me, body: text
      }).select("id,conversation_id,sender_id,body,created_at,read_at").single();
      if (error) throw error;
      await sendConversationPush(client, conversationId, me, text);
      return reply(200, { message: data });
    }

    if (action === "send_sticker") {
      const conversationId = String(body.conversation_id ?? "");
      const sticker = String(body.sticker ?? "");
      const allowedStickers = new Set(["😂","❤️","🔥","👏","🥹","😍","🎉","🙏","💯","🤝","👀","🤣"]);
      if (!allowedStickers.has(sticker)) return reply(400, { error: "unsupported_sticker" });
      const { data, error } = await client.from("dm_messages").insert({
        conversation_id: conversationId, sender_id: me, body: sticker, message_type: "sticker"
      }).select("id,conversation_id,sender_id,body,created_at,read_at,message_type").single();
      if (error) throw error;
      await sendConversationPush(client, conversationId, me, sticker);
      return reply(200, { message: data });
    }
    if (action === "send_media") {
      const conversationId = String(body.conversation_id ?? "");
      const mediaPath = String(body.media_path ?? "");
      const mediaMime = String(body.media_mime ?? "");
      const mediaName = String(body.media_name ?? "").slice(0, 180);
      const mediaType = String(body.message_type ?? "");
      const allowed = new Set(["image", "video", "audio", "gif", "sticker"]);
      if (!allowed.has(mediaType) || !mediaPath.startsWith(conversationId + "/" + me + "/")) return reply(400, { error: "invalid_attachment" });
      if (!["image/jpeg","image/png","image/webp","image/gif","video/mp4","video/quicktime","audio/mp4","audio/mpeg","audio/ogg","audio/webm"].includes(mediaMime)) return reply(400, { error: "unsupported_media_type" });
      const { data, error } = await client.from("dm_messages").insert({
        conversation_id: conversationId, sender_id: me, body: null, message_type: mediaType,
        media_path: mediaPath, media_mime: mediaMime, media_name: mediaName
      }).select("id,conversation_id,sender_id,body,created_at,read_at,message_type,media_path,media_mime,media_name,media_duration_ms").single();
      if (error) throw error;
      const { data: signed, error: signError } = await client.storage.from("dm-media").createSignedUrl(mediaPath, 3600);
      if (signError) throw signError;
      await sendConversationPush(client, conversationId, me, mediaType === "image" ? "Photo" : mediaType === "video" ? "Video" : mediaType === "gif" ? "GIF" : "Voice message");
      return reply(200, { message: { ...data, media_url: signed.signedUrl } });
    }
    if (action === "delete_message") {
      const messageId = String(body.message_id ?? "");
      const { data, error } = await client.from("dm_messages").delete()
        .eq("id", messageId).eq("sender_id", me).select("id").maybeSingle();
      if (error) throw error;
      if (!data) return reply(403, { error: "message_cannot_be_deleted" });
      return reply(200, { deleted: true });
    }

    if (action === "request_decision") {
      const conversationId = String(body.conversation_id ?? "");
      const decision = String(body.decision ?? "");
      if (!["accepted", "rejected"].includes(decision)) return reply(400, { error: "invalid_decision" });
      const { data, error } = await client.from("dm_conversations").update({ status: decision })
        .eq("id", conversationId).eq("status", "pending").neq("requested_by", me)
        .select("id,status").maybeSingle();
      if (error) throw error;
      if (!data) return reply(403, { error: "request_not_available" });
      return reply(200, { conversation: data });
    }

    if (action === "settings") {
      const conversationId = String(body.conversation_id ?? "");
      const patch: Record<string, unknown> = {};
      for (const key of ["is_pinned", "is_muted", "is_hidden"]) {
        if (typeof body[key] === "boolean") patch[key] = body[key];
      }
      const { data, error } = await client.from("dm_conversation_settings")
        .upsert({ conversation_id: conversationId, user_id: me, ...patch }, { onConflict: "conversation_id,user_id" })
        .select("*").single();
      if (error) throw error;
      return reply(200, { settings: data });
    }

    if (action === "moderation_access") {
      const role = String(user.app_metadata?.role ?? "");
      return reply(200, { allowed: role === "moderator" || role === "admin" });
    }

    if (action === "moderation_list") {
      const role = String(user.app_metadata?.role ?? "");
      if (role !== "moderator" && role !== "admin") return reply(403, { error: "moderator_access_required" });
      const { data, error } = await client.from("dm_reports")
        .select("id,conversation_id,reporter_id,reported_user_id,reason,status,created_at,reviewed_at,moderation_note")
        .order("created_at", { ascending: false }).limit(100);
      if (error) throw error;
      return reply(200, { reports: data ?? [] });
    }

    if (action === "moderation_decide") {
      const role = String(user.app_metadata?.role ?? "");
      if (role !== "moderator" && role !== "admin") return reply(403, { error: "moderator_access_required" });
      const reportId = String(body.report_id ?? "");
      const status = String(body.status ?? "");
      const note = String(body.note ?? "").trim().slice(0, 500);
      if (!["reviewing","resolved","dismissed"].includes(status)) return reply(400, { error: "invalid_moderation_status" });
      const { data, error } = await client.from("dm_reports").update({
        status, reviewed_by: me, reviewed_at: new Date().toISOString(), moderation_note: note || null
      }).eq("id", reportId).select("id,status,reviewed_at").maybeSingle();
      if (error) throw error;
      if (!data) return reply(404, { error: "report_not_found" });
      return reply(200, { report: data });
    }
    if (action === "report") {
      const conversationId = String(body.conversation_id ?? "");
      const reportedUser = String(body.reported_user_id ?? "");
      const reason = String(body.reason ?? "").trim().slice(0, 500);
      if (reason.length < 3) return reply(400, { error: "please_provide_a_reason" });
      const { error } = await client.from("dm_reports").insert({
        conversation_id: conversationId, reporter_id: me, reported_user_id: reportedUser, reason
      });
      if (error) throw error;
      return reply(200, { reported: true });
    }

    return reply(400, { error: "unknown_action" });
  } catch (error) {
    console.error("direct-messages", error);
    return reply(400, { error: error instanceof Error ? error.message : "request_failed" });
  }
});
