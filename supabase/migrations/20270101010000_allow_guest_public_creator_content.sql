-- Let logged-out visitors browse content explicitly marked public on public creator profiles.
-- The same creator-privacy checks continue to hide private profile content from guests.

drop policy if exists "Playlists respect creator privacy" on public.creator_playlists;
create policy "Playlists respect creator privacy" on public.creator_playlists
for select to anon, authenticated using (
  user_id = (select auth.uid()) or (
    is_public and exists (
      select 1
      from public.profiles p
      where p.id = creator_playlists.user_id
        and (
          not p.is_private
          or exists (
            select 1
            from public.follows f
            where f.follower_id = (select auth.uid())
              and f.following_id = p.id
          )
        )
    )
  )
);

drop policy if exists "Stories respect creator privacy" on public.creator_stories;
create policy "Stories respect creator privacy" on public.creator_stories
for select to anon, authenticated using (
  user_id = (select auth.uid()) or (
    expires_at > now() and exists (
      select 1
      from public.profiles p
      where p.id = creator_stories.user_id
        and (
          not p.is_private
          or exists (
            select 1
            from public.follows f
            where f.follower_id = (select auth.uid())
              and f.following_id = p.id
          )
        )
    )
  )
);

drop policy if exists "Highlights respect creator privacy" on public.creator_story_highlights;
create policy "Highlights respect creator privacy" on public.creator_story_highlights
for select to anon, authenticated using (
  user_id = (select auth.uid()) or exists (
    select 1
    from public.profiles p
    where p.id = creator_story_highlights.user_id
      and (
        not p.is_private
        or exists (
          select 1
          from public.follows f
          where f.follower_id = (select auth.uid())
            and f.following_id = p.id
        )
      )
  )
);

drop policy if exists "Story media follows profile privacy" on storage.objects;
create policy "Story media follows profile privacy" on storage.objects
for select to anon, authenticated using (
  bucket_id = 'story-media' and exists (
    select 1
    from public.profiles p
    where p.id::text = (storage.foldername(name))[1]
      and (
        p.id = (select auth.uid())
        or not p.is_private
        or exists (
          select 1
          from public.follows f
          where f.follower_id = (select auth.uid())
            and f.following_id = p.id
        )
      )
  )
);
