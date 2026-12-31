import { sendLivePush } from "../_shared/live-push.ts";
import { createClient } from "npm:@supabase/supabase-js@2.121.0";
import { RoomServiceClient } from "npm:livekit-server-sdk@2.21.0";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, x-client-info, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const reply = (status: number, body: unknown) => new Response(JSON.stringify(body), {
  status, headers: { ...corsHeaders, "Content-Type": "application/json" },
});
const uuid = (value: unknown) => typeof value === "string" && /^[0-9a-f-]{36}$/i.test(value);
const allowedEmoji = new Set(["❤️", "👏", "😂", "🔥", "💜"]);
const allowedGifts = new Set(["heart", "flower", "star", "fire", "crown"]);
const liveKitHost = (value: string) => value.replace(/^wss:/i, "https:").replace(/^ws:/i, "http:");

Deno.serve(async (request) => {
  if (request.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (request.method !== "POST") return reply(405, { error: "method_not_allowed" });
  try {
    const url = Deno.env.get("SUPABASE_URL");
    const anonKey = Deno.env.get("SUPABASE_ANON_KEY");
    const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
    const authorization = request.headers.get("Authorization");
    if (!url || !anonKey || !serviceKey || !authorization) return reply(401, { error: "unauthorized" });

    const userClient = createClient(url, anonKey, {
      global: { headers: { Authorization: authorization } },
      auth: { persistSession: false, autoRefreshToken: false },
    });
    const { data: authData, error: authError } = await userClient.auth.getUser();
    const user = authData.user;
    if (authError || !user) return reply(401, { error: "unauthorized" });
    const admin = createClient(url, serviceKey, { auth: { persistSession: false, autoRefreshToken: false } });
    const liveUrl = Deno.env.get("LIVEKIT_URL");
    const liveKey = Deno.env.get("LIVEKIT_API_KEY");
    const liveSecret = Deno.env.get("LIVEKIT_API_SECRET");
    const roomService = liveUrl && liveKey && liveSecret
      ? new RoomServiceClient(liveKitHost(liveUrl), liveKey, liveSecret)
      : null;
    const restrictAndRemoveParticipant = async (roomName: string, identity: string) => {
      if (!roomService) return;
      try {
        await roomService.updateParticipant(roomName, identity, {
          permission: { canPublish: false, canPublishData: false, canSubscribe: true },
        });
      } catch (error) {
        console.warn("could not revoke LIVE publishing permission before disconnect", error);
      }
      try {
        await roomService.removeParticipant(roomName, identity);
      } catch (error) {
        console.warn("could not disconnect restricted LIVE participant", error);
      }
    };
    const body = await request.json();
    const action = String(body?.action ?? "");
    const streamId = String(body?.stream_id ?? "");

    const getStream = async () => {
      if (!uuid(streamId)) throw new Error("invalid_stream_id");
      const { data, error } = await admin.from("live_streams")
        .select("id,host_id,title,room_name,status,visibility,slow_mode_seconds,max_guest_slots")
        .eq("id", streamId).maybeSingle();
      if (error) throw error;
      if (!data) throw new Error("live_stream_not_found");
      return data;
    };
    const isModerator = async () => {
      const { data, error } = await admin.from("live_moderators").select("user_id")
        .eq("stream_id", streamId).eq("user_id", user.id).maybeSingle();
      if (error) throw error;
      return !!data;
    };
    const isGuest = async () => {
      const { data, error } = await admin.from("live_guest_requests").select("id,is_muted")
        .eq("stream_id", streamId).eq("guest_id", user.id).eq("status", "approved").maybeSingle();
      if (error) throw error;
      return data;
    };
    const canModerate = async (stream: any) => {
      if (stream.host_id === user.id) return true;
      const { data: ban, error } = await admin.from("live_bans").select("user_id")
        .eq("stream_id", streamId).eq("user_id", user.id).maybeSingle();
      if (error) throw error;
      return !ban && await isModerator();
    };
    const canView = async (stream: any) => {
      if (stream.host_id === user.id || await isModerator() || await isGuest()) return true;
      if (stream.visibility === "private") return false;
      if (stream.visibility === "followers") {
        const { data, error } = await admin.from("follows").select("follower_id")
          .eq("follower_id", user.id).eq("following_id", stream.host_id).maybeSingle();
        if (error) throw error;
        return !!data;
      }
      return true;
    };
    const rejectIfBanned = async () => {
      const { data, error } = await admin.from("live_bans").select("user_id")
        .eq("stream_id", streamId).eq("user_id", user.id).maybeSingle();
      if (error) throw error;
      if (data) throw new Error("you_are_banned");
    };

    if (action === "get_notification_preferences") {
      const { data, error } = await admin.from("live_notification_preferences")
        .select("push_enabled,creator_live,guest_request,guest_approved,moderator_added,replay_ready,live_reminder,live_mention,stream_scheduled")
        .eq("user_id", user.id).maybeSingle();
      if (error) throw error;
      return reply(200, { preferences: data ?? {
        push_enabled: true, creator_live: true, guest_request: true, guest_approved: true,
        moderator_added: true, replay_ready: true, live_reminder: true, live_mention: true, stream_scheduled: true,
      } });
    }

    if (action === "update_notification_preferences") {
      const allowed = ["push_enabled","creator_live","guest_request","guest_approved","moderator_added","replay_ready","live_reminder","live_mention","stream_scheduled"];
      const supplied = body.preferences && typeof body.preferences === "object" ? body.preferences : {};
      const changes: Record<string, boolean> = {};
      for (const key of allowed) {
        if (Object.prototype.hasOwnProperty.call(supplied, key)) {
          if (typeof supplied[key] !== "boolean") return reply(400, { error: "invalid_notification_preference" });
          changes[key] = supplied[key];
        }
      }
      if (!Object.keys(changes).length) return reply(400, { error: "no_notification_preferences" });
      const { data, error } = await admin.from("live_notification_preferences").upsert({
        user_id: user.id, ...changes, updated_at: new Date().toISOString(),
      }).select("push_enabled,creator_live,guest_request,guest_approved,moderator_added,replay_ready,live_reminder,live_mention,stream_scheduled").single();
      if (error) throw error;
      return reply(200, { preferences: data });
    }
    if (action === "list_comments") {
      const stream = await getStream();
      if (!await canView(stream)) return reply(403, { error: "live_stream_private" });
      await rejectIfBanned();
      const { data, error } = await admin.from("live_comments")
        .select("id,user_id,body,created_at").eq("stream_id", streamId)
        .eq("is_hidden", false).order("created_at", { ascending: false }).limit(100);
      if (error) throw error;
      return reply(200, { comments: (data ?? []).reverse() });
    }

    if (action === "post_comment") {
      const stream = await getStream();
      if (stream.status !== "live") return reply(409, { error: "live_stream_ended" });
      if (!await canView(stream)) return reply(403, { error: "live_stream_private" });
      await rejectIfBanned();
      const text = typeof body.body === "string" ? body.body.trim() : "";
      if (!text || text.length > 500) return reply(400, { error: "invalid_comment" });
      if (stream.slow_mode_seconds > 0) {
        const since = new Date(Date.now() - stream.slow_mode_seconds * 1000).toISOString();
        const { data: recent, error: recentError } = await admin.from("live_comments")
          .select("id").eq("stream_id", streamId).eq("user_id", user.id)
          .gte("created_at", since).limit(1);
        if (recentError) throw recentError;
        if (recent?.length) return reply(429, { error: "live_slow_mode", retry_after_seconds: stream.slow_mode_seconds });
      }
      const { data, error } = await admin.from("live_comments")
        .insert({ stream_id: streamId, user_id: user.id, body: text })
        .select("id,user_id,body,created_at").single();
      if (error) throw error;
      return reply(200, { comment: data });
    }

    if (action === "react") {
      const stream = await getStream();
      if (stream.status !== "live" || !await canView(stream)) return reply(403, { error: "live_stream_unavailable" });
      await rejectIfBanned();
      const emoji = String(body.emoji ?? "");
      if (!allowedEmoji.has(emoji)) return reply(400, { error: "invalid_reaction" });
      const { data, error } = await admin.from("live_reactions")
        .insert({ stream_id: streamId, user_id: user.id, emoji }).select("id,emoji,created_at").single();
      if (error) throw error;
      return reply(200, { reaction: data });
    }

    if (action === "send_gift") {
      const stream = await getStream();
      if (stream.status !== "live" || !await canView(stream)) return reply(403, { error: "live_stream_unavailable" });
      await rejectIfBanned();
      const gift = String(body.gift_code ?? "");
      if (!allowedGifts.has(gift)) return reply(400, { error: "invalid_gift" });
      const { data, error } = await admin.from("live_gifts")
        .insert({ stream_id: streamId, sender_id: user.id, gift_code: gift })
        .select("id,gift_code,created_at").single();
      if (error) throw error;
      return reply(200, { gift: data });
    }

    if (action === "request_guest") {
      const stream = await getStream();
      if (stream.status !== "live" || stream.host_id === user.id) return reply(409, { error: "guest_request_unavailable" });
      await rejectIfBanned();
      // A private-stream invite link lets a non-member request access without viewing the room.
      if (!["private", "followers"].includes(stream.visibility) && !await canView(stream)) {
        return reply(403, { error: "live_stream_private" });
      }
      const { data: existingRequest, error: existingError } = await admin.from("live_guest_requests")
        .select("status").eq("stream_id", streamId).eq("guest_id", user.id).maybeSingle();
      if (existingError) throw existingError;
      if (existingRequest?.status === "approved") return reply(409, { error: "guest_already_approved" });
      const { data, error } = await admin.from("live_guest_requests").upsert({
        stream_id: streamId, guest_id: user.id, status: "pending", updated_at: new Date().toISOString(),
      }, { onConflict: "stream_id,guest_id" }).select("id,status,created_at").single();
      if (error) throw error;
      const { error: notificationError } = await admin.from("live_notifications").upsert({
        user_id: stream.host_id, actor_id: user.id, stream_id: streamId, kind: "guest_request",
        read_at: null, created_at: new Date().toISOString(),
      }, { onConflict: "user_id,stream_id,kind,actor_id" });
      if (notificationError) console.error("guest request notification failed", notificationError);
      await sendLivePush(admin, [stream.host_id], {
        title: "LIVE guest request",
        body: "Someone has requested to join your LIVE.",
        data: { type: "live_guest_request", stream_id: streamId, request_id: data.id },
      });
      return reply(200, { request: data });
    }

    if (action === "list_guest_requests") {
      const stream = await getStream();
      if (!await canModerate(stream)) return reply(403, { error: "moderation_permission_required" });
      const { data, error } = await admin.from("live_guest_requests")
        .select("id,guest_id,status,is_muted,created_at,updated_at")
        .eq("stream_id", streamId).order("created_at", { ascending: true }).limit(100);
      if (error) throw error;
      return reply(200, { requests: data ?? [] });
    }

    if (action === "decide_guest") {
      const stream = await getStream();
      if (stream.host_id !== user.id) return reply(403, { error: "host_only_action" });
      const requestId = String(body.request_id ?? "");
      const decision = String(body.decision ?? "");
      if (!uuid(requestId) || !["approved", "rejected", "removed"].includes(decision)) {
        return reply(400, { error: "invalid_guest_decision" });
      }
      let guestRequest: any;
      if (decision === "approved") {
        const { error: approveError } = await admin.rpc("approve_live_guest_request", {
          p_stream_id: streamId,
          p_request_id: requestId,
          p_max_guest_slots: stream.max_guest_slots,
        });
        if (approveError) {
          if (approveError.message?.includes("guest_slots_full")) return reply(409, { error: "guest_slots_full" });
          if (approveError.message?.includes("guest_request_not_found")) return reply(404, { error: "guest_request_not_found" });
          throw approveError;
        }
        const { data, error } = await admin.from("live_guest_requests")
          .select("id,guest_id,status").eq("id", requestId).eq("stream_id", streamId).single();
        if (error) throw error;
        guestRequest = data;
      } else {
        const { data, error } = await admin.from("live_guest_requests")
          .update({ status: decision, updated_at: new Date().toISOString() })
          .eq("id", requestId).eq("stream_id", streamId)
          .select("id,guest_id,status").single();
        if (error) throw error;
        guestRequest = data;
      }
      if (decision === "removed") {
        await restrictAndRemoveParticipant(stream.room_name, guestRequest.guest_id);
        const removedAt = new Date().toISOString();
        await admin.from("live_stream_participants").update({
          left_at: removedAt, last_seen_at: removedAt,
        }).eq("stream_id", streamId).eq("user_id", guestRequest.guest_id).is("left_at", null);
        const { error: notificationError } = await admin.from("live_notifications").upsert({
          user_id: guestRequest.guest_id, actor_id: user.id, stream_id: streamId, kind: "guest_removed",
          read_at: null, created_at: removedAt,
        }, { onConflict: "user_id,stream_id,kind,actor_id" });
        if (notificationError) console.warn("guest removal notification record failed", notificationError);
        await sendLivePush(admin, [guestRequest.guest_id], {
          title: "You were removed from the LIVE stage",
          body: "The host removed you from the guest stage. You may still watch if the stream allows it.",
          data: { type: "live_guest_removed", stream_id: streamId },
        });
      }
      if (decision === "approved") {
        const { error: notificationError } = await admin.from("live_notifications").upsert({
          user_id: guestRequest.guest_id, actor_id: user.id, stream_id: streamId, kind: "guest_approved",
          read_at: null, created_at: new Date().toISOString(),
        }, { onConflict: "user_id,stream_id,kind,actor_id" });
        if (notificationError) console.warn("guest approval notification record failed", notificationError);
        await sendLivePush(admin, [guestRequest.guest_id], {
          title: "Guest request approved",
          body: "The host approved your request to join the LIVE.",
          data: { type: "live_guest_approved", stream_id: streamId },
        });
      }
      if (decision === "rejected") {
        const { error: notificationError } = await admin.from("live_notifications").upsert({
          user_id: guestRequest.guest_id, actor_id: user.id, stream_id: streamId, kind: "guest_rejected",
          read_at: null, created_at: new Date().toISOString(),
        }, { onConflict: "user_id,stream_id,kind,actor_id" });
        if (notificationError) console.warn("guest rejection notification record failed", notificationError);
        await sendLivePush(admin, [guestRequest.guest_id], {
          title: "Guest request declined",
          body: "The host declined your request to join the LIVE.",
          data: { type: "live_guest_rejected", stream_id: streamId },
        });
      }
      return reply(200, { request: guestRequest });
    }

    if (action === "set_guest_muted") {
      const stream = await getStream();
      if (!await canModerate(stream)) return reply(403, { error: "moderation_permission_required" });
      const target = String(body.user_id ?? "");
      const muted = body.muted === true;
      if (!uuid(target) || target === stream.host_id) return reply(400, { error: "invalid_guest_target" });
      const { data, error } = await admin.from("live_guest_requests")
        .update({ is_muted: muted, updated_at: new Date().toISOString() })
        .eq("stream_id", streamId).eq("guest_id", target).eq("status", "approved")
        .select("guest_id,is_muted").maybeSingle();
      if (error) throw error;
      if (!data) return reply(404, { error: "approved_guest_not_found" });
      if (muted) {
        await restrictAndRemoveParticipant(stream.room_name, target);
        const mutedAt = new Date().toISOString();
        await admin.from("live_stream_participants").update({
          left_at: mutedAt, last_seen_at: mutedAt,
        }).eq("stream_id", streamId).eq("user_id", target).is("left_at", null);
      }
      return reply(200, { guest: data });
    }

    if (action === "add_moderator" || action === "remove_moderator") {
      const stream = await getStream();
      if (stream.host_id !== user.id) return reply(403, { error: "host_only_action" });
      const target = String(body.user_id ?? "");
      if (!uuid(target) || target === user.id) return reply(400, { error: "invalid_moderator" });
      if (action === "add_moderator") {
        const { error } = await admin.from("live_moderators")
          .upsert({ stream_id: streamId, user_id: target, granted_by: user.id });
        if (error) throw error;
        const { error: notificationError } = await admin.from("live_notifications").upsert({
          user_id: target, actor_id: user.id, stream_id: streamId, kind: "moderator_added",
          read_at: null, created_at: new Date().toISOString(),
        }, { onConflict: "user_id,stream_id,kind,actor_id" });
        if (notificationError) console.warn("moderator notification record failed", notificationError);
        await sendLivePush(admin, [target], {
          title: "You are a LIVE moderator",
          body: "A creator has added you as a moderator.",
          data: { type: "live_moderator_added", stream_id: streamId },
        });
      } else {
        const { error } = await admin.from("live_moderators").delete().eq("stream_id", streamId).eq("user_id", target);
        if (error) throw error;
      }
      return reply(200, { success: true });
    }

    if (action === "list_bans" || action === "list_moderators") {
      const stream = await getStream();
      if (!await canModerate(stream)) return reply(403, { error: "moderation_permission_required" });
      if (action === "list_bans") {
        const { data, error } = await admin.from("live_bans").select("user_id,reason,created_at")
          .eq("stream_id", streamId).order("created_at", { ascending: false }).limit(100);
        if (error) throw error;
        return reply(200, { bans: data ?? [] });
      }
      const { data, error } = await admin.from("live_moderators").select("user_id,created_at")
        .eq("stream_id", streamId).order("created_at", { ascending: false }).limit(100);
      if (error) throw error;
      return reply(200, { moderators: data ?? [] });
    }
    if (action === "ban_user" || action === "unban_user") {
      const stream = await getStream();
      if (!await canModerate(stream)) return reply(403, { error: "moderation_permission_required" });
      const target = String(body.user_id ?? "");
      if (!uuid(target) || target === stream.host_id || target === user.id) return reply(400, { error: "invalid_ban_target" });
      if (action === "ban_user") {
        const reason = typeof body.reason === "string" ? body.reason.trim().slice(0, 300) : null;
        const { error } = await admin.from("live_bans").upsert({
          stream_id: streamId, user_id: target, reason, banned_by: user.id,
        });
        if (error) throw error;
        await admin.from("live_guest_requests").update({ status: "removed", updated_at: new Date().toISOString() })
          .eq("stream_id", streamId).eq("guest_id", target);
        await restrictAndRemoveParticipant(stream.room_name, target);
        const bannedAt = new Date().toISOString();
        await admin.from("live_stream_participants").update({
          left_at: bannedAt, last_seen_at: bannedAt,
        }).eq("stream_id", streamId).eq("user_id", target).is("left_at", null);
      } else {
        const { error } = await admin.from("live_bans").delete().eq("stream_id", streamId).eq("user_id", target);
        if (error) throw error;
      }
      return reply(200, { success: true });
    }

    if (action === "hide_comment") {
      const stream = await getStream();
      if (!await canModerate(stream)) return reply(403, { error: "moderation_permission_required" });
      const commentId = String(body.comment_id ?? "");
      if (!uuid(commentId)) return reply(400, { error: "invalid_comment_id" });
      const { error } = await admin.from("live_comments").update({ is_hidden: true })
        .eq("id", commentId).eq("stream_id", streamId);
      if (error) throw error;
      return reply(200, { hidden: true });
    }

    if (action === "set_slow_mode") {
      const stream = await getStream();
      if (stream.host_id !== user.id) return reply(403, { error: "host_only_action" });
      const seconds = Number(body.seconds);
      if (!Number.isInteger(seconds) || seconds < 0 || seconds > 60) return reply(400, { error: "invalid_slow_mode" });
      const { error } = await admin.from("live_streams").update({ slow_mode_seconds: seconds }).eq("id", streamId);
      if (error) throw error;
      return reply(200, { slow_mode_seconds: seconds });
    }

    if (action === "report_live") {
      const stream = await getStream();
      if (stream.status !== "live") return reply(409, { error: "live_stream_ended" });
      const reason = typeof body.reason === "string" ? body.reason.trim() : "";
      if (reason.length < 3 || reason.length > 500) return reply(400, { error: "invalid_report_reason" });
      const { data, error } = await admin.from("live_reports")
        .insert({ stream_id: streamId, reporter_id: user.id, reason })
        .select("id,created_at").single();
      if (error) throw error;
      return reply(200, { report: data });
    }

    if (action === "list_notifications") {
      const { data, error } = await admin.from("live_notifications")
        .select("id,actor_id,stream_id,kind,read_at,created_at")
        .eq("user_id", user.id).order("created_at", { ascending: false }).limit(50);
      if (error) throw error;
      return reply(200, { notifications: data ?? [] });
    }

    if (action === "mark_notifications_read") {
      const ids = Array.isArray(body.notification_ids) ? body.notification_ids.filter(uuid).slice(0, 50) : [];
      let query = admin.from("live_notifications").update({ read_at: new Date().toISOString() }).eq("user_id", user.id);
      if (ids.length) query = query.in("id", ids);
      else query = query.is("read_at", null);
      const { error } = await query;
      if (error) throw error;
      return reply(200, { updated: true });
    }

    return reply(400, { error: "unsupported_action" });
  } catch (error) {
    const message = error instanceof Error ? error.message : "internal_error";
    const status = message === "invalid_stream_id" ? 400
      : message === "live_stream_not_found" ? 404
      : message === "you_are_banned" ? 403
      : message === "live_stream_not_active" ? 409 : 500;
    if (status === 500) console.error("live-social error", error);
    return reply(status, { error: message });
  }
});
