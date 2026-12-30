# SephLoop feed contract

The Android client reads the public feed from `public.videos` through Supabase
PostgREST. The query is restricted to rows with `status = published` and
`visibility = public`, ordered newest first, with a maximum page size of 50.

Row-level security remains the authorization boundary. The client does not
attempt to bypass RLS or use a service-role key.

The current Android feed is metadata-only. A non-empty `playback_url` is not
assumed to be permanent or publicly accessible. Playback must be connected to
the trusted Backblaze B2 delivery/signing flow before rendering media.

The current feed query does not implement personalized ranking, pagination,
friends/following tabs, or view tracking. Those are separate implementations.
