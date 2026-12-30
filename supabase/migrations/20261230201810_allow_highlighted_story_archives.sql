-- Allow expired stories to remain readable when retained in an accessible profile highlight.
drop policy if exists "Stories respect creator privacy" on public.creator_stories;
create policy "Stories respect creator privacy and highlights" on public.creator_stories
for select to authenticated using (
  user_id = (select auth.uid())
  or exists (
    select 1 from public.profiles p
    where p.id = user_id and (
      (expires_at > now() and (
        not p.is_private or exists (
          select 1 from public.follows f
          where f.follower_id = (select auth.uid()) and f.following_id = p.id
        )
      ))
      or exists (
        select 1
        from public.creator_story_highlight_items hi
        join public.creator_story_highlights h on h.id = hi.highlight_id
        where hi.story_id = creator_stories.id
          and h.user_id = p.id
          and (
            not p.is_private or exists (
              select 1 from public.follows f
              where f.follower_id = (select auth.uid()) and f.following_id = p.id
            )
          )
      )
    )
  )
);
