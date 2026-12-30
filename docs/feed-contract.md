# SephLoop feed contract

## Current Android implementation

The Android client reads public published videos from `public.videos` through Supabase PostgREST. It filters to `status = published` and `visibility = public`, orders newest first, and uses inclusive offset ranges with a page size of 30. The vertical pager requests the next range as the viewer approaches the end of the loaded list.

Row-level security remains the authorization boundary. The client does not bypass RLS or use a service-role key.

The feed UI uses AndroidX Media3 and can play a video when a secure `playback_url` is present in the decoded model. The current PostgREST metadata query does not itself produce a signed B2 playback URL, so the app deliberately shows a preview placeholder rather than trying to read private B2 objects directly.

## Deployed Edge Function

The deployed `video-feed` Edge Function supports the server-side feed modes:

- `for_you`
- `following`
- `friends`
- `trending`
- `profile`

It is responsible for authorization, cursor pagination, creator profile metadata and short-lived B2 playback/thumbnail URLs. The Android gateway permits this public app function, but the Android repository has not yet been switched to it because the exact deployed request and response JSON contract has not been exported into this repository.

Do not invent request keys or response fields. Once the deployed function source or its exact contract is available, replace the metadata-only PostgREST repository with the signed Edge Function response and preserve the current RLS-protected fallback only where appropriate.

## Interaction data

The client currently contains repository operations for likes, comments, bookmarks, follow relationships and view events. Those operations still require live verification against the hosted table definitions, unique constraints, triggers and RLS policies before they are considered production-verified.
