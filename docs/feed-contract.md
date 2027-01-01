# SephLoop feed contract

## Android feeds

The main vertical feed exposes four modes:

- For You — published public posts ranked per viewer using recent watch history, likes, comments, bookmarks, followed creators, language, country, freshness, engagement and creator diversity.
- Following — published posts from creators the signed-in viewer follows. Public and followers-only posts are eligible when Supabase RLS allows access.
- Friends — posts from mutual follows.
- Trending — public published posts from the last seven days, ordered by view count, then publication time and ID.

A post is one original video or one original photo. Both media types share the existing videos table and social interactions. The media_type field identifies video or image. The Android client calls the authenticated video-feed Edge Function through EdgeFunctionGateway. It requests ten posts per page. The server validates the user session, applies feed-mode filters, attaches creator metadata and returns short-lived signed B2 URLs: video playback URLs for videos and original-image URLs for photos.

During video playback, Android records watch progress in roughly five-second batches and marks a completed viewing cycle when the looping player restarts. Photo posts record a view when opened in the active feed. These events feed the viewer's creator-affinity score.

## Cursor pagination

The function fetches one extra row to determine whether another page exists and returns next_cursor plus has_more. Cursors are bound to their feed mode and use stable ordering keys:

- For You / Following / Friends: created_at and id.
- Trending: view_count, created_at and id.

The vertical pager preloads the next page when the viewer is within four posts of the end of the loaded feed. Appended pages are de-duplicated by post ID. If a later page fails, Retry requests that same cursor instead of discarding the already loaded feed.

Changing feed tabs starts a fresh first-page request. Each tab has its own empty-state explanation. The server remains responsible for authorization; the Android app never uses a service-role key.

## Other supported modes

The same Edge Function also supports profile and saved modes for creator-profile galleries and bookmarked posts. These are not shown as tabs in the main feed.

## Recommendation scope

For You uses a server-side personalized ranking function. It builds creator affinity from the viewer's recent likes, comments, bookmarks and watch history; adds follow, language and country relevance; considers post engagement and freshness; penalizes posts watched in the last three days; and applies a creator-diversity adjustment. The scoring is explainable and does not require an external AI API or paid model. New users receive a cold-start blend of fresh, engaging public posts with a small deterministic exploration component. Trending remains a separate seven-day view-count ranking.

## Sound reuse

Sound extraction, sound mixing and the feed's Use sound action are not part of the first-build publishing flow. Existing sound records and sound-library code are retained for a future release, but new posts are uploaded and published without changing their audio.
