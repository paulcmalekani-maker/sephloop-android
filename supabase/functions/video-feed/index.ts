import { createClient } from "npm:@supabase/supabase-js@2.121.0";
import { GetObjectCommand } from "npm:@aws-sdk/client-s3@3.850.0";
import { getSignedUrl } from "npm:@aws-sdk/s3-request-presigner@3.850.0";
import { getStorageConnection } from "../_shared/b2-storage.ts";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, x-client-info, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { ...corsHeaders, "Content-Type": "application/json" } });


type Cursor = {
  mode: string;
  created_at?: string;
  id?: string;
  view_count?: number;
  score?: number;
};

function decodeCursor(value: unknown, mode: string): Cursor | null {
  if (typeof value !== "string" || !value) return null;
  try {
    const parsed = JSON.parse(atob(value)) as Cursor;
    if (parsed.mode !== mode) throw new Error("Cursor belongs to a different feed.");
    return parsed;
  } catch {
    throw new Error("Invalid feed cursor.");
  }
}

function encodeCursor(value: Cursor): string {
  return btoa(JSON.stringify(value));
}

Deno.serve(async (request) => {
  if (request.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (request.method !== "POST") return json(405, { error: "method_not_allowed" });

  try {
    const url = Deno.env.get("SUPABASE_URL");
    const anonKey = Deno.env.get("SUPABASE_ANON_KEY");
    const authorization = request.headers.get("Authorization") ?? `Bearer ${anonKey ?? ""}`;
    if (!url || !anonKey) return json(503, { error: "server_not_configured" });

    const supabase = createClient(url, anonKey, {
      global: { headers: { Authorization: authorization } },
      auth: { persistSession: false, autoRefreshToken: false },
    });
    const { data: userData, error: userError } = await supabase.auth.getUser();
    const viewer = userError ? null : userData.user;

    const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
    if (!serviceRoleKey) return json(503, { error: "server_not_configured" });
    const admin = createClient(url, serviceRoleKey, {
      auth: { persistSession: false, autoRefreshToken: false },
    });

    const body = await request.json();
    const mode = String(body.mode ?? "for_you");
    const allowedModes = ["for_you", "following", "friends", "trending", "profile", "saved"];
    if (!allowedModes.includes(mode)) return json(400, { error: "invalid_feed_mode" });
    if (!viewer && !["for_you", "trending", "profile"].includes(mode)) {
      return json(401, { error: "authentication_required" });
    }
    const limit = Math.max(1, Math.min(20, Number.isInteger(body.limit) ? body.limit : 10));
    const cursor = decodeCursor(body.cursor, mode);
    const profileId = mode === "profile"
      ? String(body.profile_id ?? viewer?.id ?? "")
      : null;
    if (mode === "profile" && !profileId) return json(400, { error: "profile_id_required" });
    if (profileId && !/^[0-9a-f-]{36}$/i.test(profileId)) return json(400, { error: "invalid_profile_id" });

    let creatorIds: string[] | null = null;
    if (mode === "following" || mode === "friends") {
      const { data: outgoing, error: outgoingError } = await supabase
        .from("follows").select("following_id").eq("follower_id", viewer!.id);
      if (outgoingError) throw outgoingError;
      const followingIds = (outgoing ?? []).map((row: { following_id: string }) => row.following_id);

      if (mode === "following") {
        creatorIds = followingIds;
      } else if (followingIds.length) {
        const { data: incoming, error: incomingError } = await supabase
          .from("follows").select("follower_id").eq("following_id", viewer!.id);
        if (incomingError) throw incomingError;
        const followerIds = new Set((incoming ?? []).map((row: { follower_id: string }) => row.follower_id));
        creatorIds = followingIds.filter((id: string) => followerIds.has(id));
      } else {
        creatorIds = [];
      }
      if (!creatorIds.length) {
        return json(200, { mode, videos: [], next_cursor: null, has_more: false });
      }
    }

    const videoColumns = "id,user_id,caption,storage_key,storage_account_id,playback_storage_key,thumbnail_storage_key,duration_seconds,media_type,mime_type,file_size_bytes,visibility,status,country_code,language_code,like_count,comment_count,view_count,share_count,bookmark_count,created_at,sound_id";
    let page: Record<string, unknown>[] = [];
    let hasMore = false;
    let nextCursor: string | null = null;

    if (mode === "saved") {
      let bookmarkQuery = supabase.from("bookmarks").select("video_id,created_at").eq("user_id", viewer!.id);
      if (cursor?.created_at && cursor.id) {
        bookmarkQuery = bookmarkQuery.or("created_at.lt." + cursor.created_at + ",and(created_at.eq." + cursor.created_at + ",video_id.lt." + cursor.id + ")");
      }
      const { data: bookmarks, error: bookmarkError } = await bookmarkQuery
        .order("created_at", { ascending: false }).order("video_id", { ascending: false }).limit(limit + 1);
      if (bookmarkError) throw bookmarkError;
      const bookmarkPage = (bookmarks ?? []).slice(0, limit) as { video_id: string; created_at: string }[];
      hasMore = (bookmarks ?? []).length > limit;
      if (bookmarkPage.length) {
        const ids = bookmarkPage.map((bookmark) => bookmark.video_id);
        const { data: savedRows, error: savedError } = await supabase.from("videos")
          .select(videoColumns).in("id", ids).eq("status", "published");
        if (savedError) throw savedError;
        const savedMap = new Map((savedRows ?? []).map((video: Record<string, unknown>) => [String(video.id), video]));
        page = bookmarkPage.map((bookmark) => savedMap.get(bookmark.video_id))
          .filter((video): video is Record<string, unknown> => Boolean(video));
        const lastBookmark = bookmarkPage[bookmarkPage.length - 1];
        nextCursor = hasMore ? encodeCursor({ mode, created_at: lastBookmark.created_at, id: lastBookmark.video_id }) : null;
      }
    } else if (mode === "for_you" && viewer && body.personalized === true) {
      const { data: ranked, error: rankingError } = await supabase.rpc(
        "get_personalized_video_feed",
        {
          p_limit: limit + 1,
          p_cursor_score: cursor?.score ?? null,
          p_cursor_created_at: cursor?.created_at ?? null,
          p_cursor_id: cursor?.id ?? null,
        },
      );
      if (rankingError) throw rankingError;
      const rankedRows = (ranked ?? []) as {
        video_id: string;
        recommendation_score: number | string;
        video_created_at: string;
      }[];
      hasMore = rankedRows.length > limit;
      const rankedPage = rankedRows.slice(0, limit);
      if (rankedPage.length) {
        const ids = rankedPage.map((row) => row.video_id);
        const { data: videoRows, error: videoError } = await supabase
          .from("videos")
          .select(videoColumns)
          .in("id", ids)
          .eq("status", "published");
        if (videoError) throw videoError;
        const videoMap = new Map(
          (videoRows ?? []).map((video: Record<string, unknown>) => [String(video.id), video]),
        );
        page = rankedPage
          .map((row) => videoMap.get(row.video_id))
          .filter((video): video is Record<string, unknown> => Boolean(video));
        const last = rankedPage[rankedPage.length - 1];
        nextCursor = hasMore
          ? encodeCursor({
              mode,
              created_at: last.video_created_at,
              id: last.video_id,
              score: Number(last.recommendation_score),
            })
          : null;
      }
    } else {
      let query = supabase.from("videos").select(videoColumns).eq("status", "published");
      if (mode === "for_you" || mode === "trending") query = query.eq("visibility", "public");
      else if (mode === "following" || mode === "friends") query = query.in("user_id", creatorIds ?? []).in("visibility", ["public", "followers"]);
      else if (mode === "profile" && profileId) query = query.eq("user_id", profileId);

      if (mode === "trending") {
      const cutoff = new Date(Date.now() - 7 * 24 * 60 * 60 * 1000).toISOString();
      query = query.gte("created_at", cutoff);
    }

    if (cursor?.created_at && cursor.id) {
      if (mode === "trending" && typeof cursor.view_count === "number") {
        query = query.or(
          `view_count.lt.${cursor.view_count},and(view_count.eq.${cursor.view_count},created_at.lt.${cursor.created_at}),and(view_count.eq.${cursor.view_count},created_at.eq.${cursor.created_at},id.lt.${cursor.id})`,
        );
      } else {
        query = query.or(
          `created_at.lt.${cursor.created_at},and(created_at.eq.${cursor.created_at},id.lt.${cursor.id})`,
        );
      }
    }

      if (mode === "trending") query = query.order("view_count", { ascending: false }).order("created_at", { ascending: false }).order("id", { ascending: false });
      else query = query.order("created_at", { ascending: false }).order("id", { ascending: false });
      const { data: rows, error: feedError } = await query.limit(limit + 1);
      if (feedError) throw feedError;
      hasMore = (rows ?? []).length > limit;
      page = ((rows ?? []).slice(0, limit)) as Record<string, unknown>[];
      if (page.length) {
        const last = page[page.length - 1];
        nextCursor = hasMore ? encodeCursor({ mode, created_at: String(last.created_at), id: String(last.id), ...(mode === "trending" ? { view_count: Number(last.view_count) } : {}) }) : null;
      }
    }
    if (!page.length) return json(200, { mode, videos: [], next_cursor: null, has_more: false });

    const creatorIdsOnPage = [
      ...new Set(page.map((video) => String(video.user_id))),
    ];
    const { data: creators, error: creatorsError } = await supabase
      .from("profiles")
      .select("id,username,display_name,avatar_url,is_verified")
      .in("id", creatorIdsOnPage);
    if (creatorsError) throw creatorsError;
    const creatorMap = new Map((creators ?? []).map((creator: { id: string }) => [creator.id, creator]));

    const videos = await Promise.all(page.map(async (video: Record<string, unknown>) => {
      let playbackUrl: string | null = null;
      let thumbnailUrl: string | null = null;
      let storageUnavailable = false;
      try {
        const accountId = String(video.storage_account_id ?? "");
        if (!accountId) throw new Error("Video storage location is missing.");
        const storage = await getStorageConnection(admin, accountId);
        if (video.media_type === "image") {
          thumbnailUrl = await getSignedUrl(
            storage.client,
            new GetObjectCommand({ Bucket: storage.bucket, Key: String(video.storage_key) }),
            { expiresIn: 900 },
          );
        } else {
          const playbackKey = typeof video.playback_storage_key === "string"
            ? video.playback_storage_key : String(video.storage_key);
          playbackUrl = await getSignedUrl(
            storage.client,
            new GetObjectCommand({ Bucket: storage.bucket, Key: playbackKey }),
            { expiresIn: 900 },
          );
        }
        if (video.media_type !== "image" && typeof video.thumbnail_storage_key === "string") {
          thumbnailUrl = await getSignedUrl(
            storage.client,
            new GetObjectCommand({ Bucket: storage.bucket, Key: video.thumbnail_storage_key }),
            { expiresIn: 900 },
          );
        }
      } catch (storageError) {
        storageUnavailable = true;
        console.error("video storage signing failed", video.id, storageError);
      }
      return {
        ...video,
        playback_url: playbackUrl,
        thumbnail_url: thumbnailUrl,
        storage_unavailable: storageUnavailable,
        creator: creatorMap.get(video.user_id as string) ?? null,
      };
    }));

    return json(200, { mode, videos, next_cursor: nextCursor, has_more: hasMore });
  } catch (error) {
    console.error("video-feed error", error);
    if (error instanceof Error && error.message === "Invalid feed cursor.") {
      return json(400, { error: "invalid_cursor" });
    }
    return json(500, { error: "internal_error" });
  }
});
