-- Enforce profile privacy for public-facing profile collections and story media.
drop policy if exists "Public playlists or owner can read" on public.creator_playlists;
create policy "Playlists respect creator privacy" on public.creator_playlists
for select to authenticated using (
  user_id = (select auth.uid()) or (
    is_public and exists (
      select 1 from public.profiles p where p.id = user_id and (
        not p.is_private or exists (
          select 1 from public.follows f where f.follower_id = (select auth.uid())
            and f.following_id = p.id
        )
      )
    )
  )
);

drop policy if exists "Stories visible to owner or active public story" on public.creator_stories;
create policy "Stories respect creator privacy" on public.creator_stories
for select to authenticated using (
  user_id = (select auth.uid()) or (
    expires_at > now() and exists (
      select 1 from public.profiles p where p.id = user_id and (
        not p.is_private or exists (
          select 1 from public.follows f where f.follower_id = (select auth.uid())
            and f.following_id = p.id
        )
      )
    )
  )
);

drop policy if exists "Highlights visible to owner or public" on public.creator_story_highlights;
create policy "Highlights respect creator privacy" on public.creator_story_highlights
for select to authenticated using (
  user_id = (select auth.uid()) or exists (
    select 1 from public.profiles p where p.id = user_id and (
      not p.is_private or exists (
        select 1 from public.follows f where f.follower_id = (select auth.uid())
          and f.following_id = p.id
      )
    )
  )
);

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('story-media', 'story-media', false, 10485760,
  array['image/jpeg','image/png','image/webp'])
on conflict (id) do update set public = false, file_size_limit = 10485760,
  allowed_mime_types = array['image/jpeg','image/png','image/webp'];

create policy "Users upload stories to their own folder" on storage.objects
for insert to authenticated with check (
  bucket_id = 'story-media' and (storage.foldername(name))[1] = (select auth.uid()::text)
);
create policy "Story media follows profile privacy" on storage.objects
for select to authenticated using (
  bucket_id = 'story-media' and exists (
    select 1 from public.profiles p where p.id::text = (storage.foldername(name))[1] and (
      p.id = (select auth.uid()) or not p.is_private or exists (
        select 1 from public.follows f where f.follower_id = (select auth.uid())
          and f.following_id = p.id
      )
    )
  )
);
create policy "Users delete their own stories" on storage.objects
for delete to authenticated using (
  bucket_id = 'story-media' and (storage.foldername(name))[1] = (select auth.uid()::text)
);
