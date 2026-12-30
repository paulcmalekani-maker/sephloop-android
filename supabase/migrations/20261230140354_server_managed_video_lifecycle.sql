-- Video lifecycle state and storage keys are server-managed only.
-- The Android client obtains upload tickets and completes uploads through
-- the authenticated Edge Function, which verifies ownership before using
-- the server-side service-role client.
revoke insert, update on public.videos from anon, authenticated;
drop policy if exists "Users upload their own videos" on public.videos;
drop policy if exists "Users update their own videos" on public.videos;
