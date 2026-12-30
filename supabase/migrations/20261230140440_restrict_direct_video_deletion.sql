-- Video deletion must also remove private B2 objects. Keep direct client
-- deletion disabled until the authenticated delete Edge Function is shipped.
revoke delete on public.videos from anon, authenticated;
drop policy if exists "Users delete their own videos" on public.videos;
