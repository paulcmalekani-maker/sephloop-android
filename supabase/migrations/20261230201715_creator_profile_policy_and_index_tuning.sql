-- Remove overlapping permissive SELECT policies and index remaining foreign keys.
drop policy if exists "Owners manage playlist videos" on public.creator_playlist_videos;
create policy "Owners insert playlist videos" on public.creator_playlist_videos
for insert to authenticated with check (
  exists (select 1 from public.creator_playlists p where p.id = playlist_id and p.user_id = (select auth.uid()))
);
create policy "Owners delete playlist videos" on public.creator_playlist_videos
for delete to authenticated using (
  exists (select 1 from public.creator_playlists p where p.id = playlist_id and p.user_id = (select auth.uid()))
);

drop policy if exists "Owners manage highlights" on public.creator_story_highlights;
create policy "Owners create highlights" on public.creator_story_highlights
for insert to authenticated with check (user_id = (select auth.uid()));
create policy "Owners update highlights" on public.creator_story_highlights
for update to authenticated using (user_id = (select auth.uid()))
with check (user_id = (select auth.uid()));
create policy "Owners delete highlights" on public.creator_story_highlights
for delete to authenticated using (user_id = (select auth.uid()));

drop policy if exists "Owners manage highlight items" on public.creator_story_highlight_items;
create policy "Owners insert highlight items" on public.creator_story_highlight_items
for insert to authenticated with check (
  exists (select 1 from public.creator_story_highlights h
    where h.id = highlight_id and h.user_id = (select auth.uid()))
);
create policy "Owners delete highlight items" on public.creator_story_highlight_items
for delete to authenticated using (
  exists (select 1 from public.creator_story_highlights h
    where h.id = highlight_id and h.user_id = (select auth.uid()))
);

create index if not exists creator_playlist_videos_video_idx on public.creator_playlist_videos(video_id);
create index if not exists creator_story_highlight_items_story_idx on public.creator_story_highlight_items(story_id);
create index if not exists profile_views_viewer_created_idx on public.profile_views(viewer_id, created_at desc);
