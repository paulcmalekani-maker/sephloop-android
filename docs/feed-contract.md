# SephLoop feed contract

## Android feeds

The main vertical feed exposes four modes:

- **For You** — published public videos ranked per viewer using recent watch history, completion/watch duration, likes, comments, bookmarks, followed creators, language, country, freshness, engagement and creator diversity.
- **Following** — published videos from creators the signed-in viewer follows. Public and followers-only videos are eligible when Supabase RLS allows access.
- **Friends** — videos from mutual follows (accounts the viewer follows that also follow the viewer).
- **Trending** — public published videos from the last seven days, ordered by view count, then publication time and ID.

The Android client calls the authenticated `video-feed` Edge Function through `EdgeFunctionGateway`. It requests ten videos per page. The server validates the user session, applies feed-mode filters, attaches creator metadata, and returns short-lived signed Backblaze B2 playback and thumbnail URLs. During playback, Android records watch progress in roughly five-second batches and marks a completed viewing cycle when the looping player restarts. These events feed the viewer's creator-affinity score; the database caps accumulated daily watch time at the video's duration.

## Cursor pagination

The function fetches one extra row to determine whether another page exists and returns `next_cursor` plus `has_more`. Cursors are bound to their feed mode and use stable ordering keys:

- For You / Following / Friends: `created_at` and `id`.
- Trending: `view_count`, `created_at` and `id`.

The vertical pager preloads the next page when the viewer is within four videos of the end of the loaded list. Appended pages are de-duplicated by video ID. If a later page fails, Retry requests that same cursor instead of discarding the already loaded feed.

Changing feed tabs starts a fresh first-page request. Each tab has its own empty-state explanation. The server remains responsible for authorization; the Android app never uses a service-role key.

## Other supported modes

The same Edge Function also supports `profile` and `saved` modes for creator-profile and bookmarked-video lists. These are not shown as tabs in the main feed.

## Recommendation scope

For You uses a server-side personalized ranking function. It builds creator affinity from the viewer's recent likes, comments, bookmarks and watch history; adds follow, language and country relevance; considers video engagement and freshness; penalizes videos watched in the last three days; and applies a creator-diversity adjustment. The scoring is deliberately explainable and does not require an external AI API or paid model. New users receive a cold-start blend of fresh, engaging public videos with a small deterministic exploration component. Trending remains a separate seven-day view-count ranking. Future iterations can add explicit skip/dwell signals, share-event history, topic embeddings, safety quality signals and offline evaluation once those events and datasets are available.
