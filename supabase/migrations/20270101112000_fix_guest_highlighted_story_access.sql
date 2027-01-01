-- Public visitors may view active stories and stories placed in public highlights.
-- Expired, unhighlighted story media remains private; private creators remain follower-only.

drop policy if exists "Stories respect creator privacy" on public.creator_stories;
drop policy if exists "Stories respect creator privacy and highlights" on public.creator_stories;
create policy "Stories respect creator privacy and highlights" on public.creator_stories
for select to anon, authenticated using (
  user_id = (select auth.uid()) or exists (
    select 1
    from public.profiles p
    where p.id = creator_stories.user_id
      and (
        (
          creator_stories.expires_at > now()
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
        or (
          exists (
            select 1
            from public.creator_story_highlight_items hi
            join public.creator_story_highlights h on h.id = hi.highlight_id
            where hi.story_id = creator_stories.id
              and h.user_id = p.id
          )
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
  )
);

drop policy if exists "Story media follows profile privacy" on storage.objects;
create policy "Story media follows profile privacy" on storage.objects
for select to anon, authenticated using (
  bucket_id = 'story-media' and exists (
    select 1
    from public.creator_stories s
    join public.profiles p on p.id = s.user_id
    where s.storage_key = name
      and (
        s.user_id = (select auth.uid())
        or (
          (
            s.expires_at > now()
            or exists (
              select 1
              from public.creator_story_highlight_items hi
              join public.creator_story_highlights h on h.id = hi.highlight_id
              where hi.story_id = s.id
                and h.user_id = s.user_id
            )
          )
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
  )
);
