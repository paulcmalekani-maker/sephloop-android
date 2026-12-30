-- Enforce creator privacy at the row-security boundary.
-- A public visibility setting must not expose a private creator's videos
-- to people who do not follow that creator.
drop policy if exists "Published public videos are visible" on public.videos;

create policy "Published videos respect creator privacy" on public.videos
for select to anon, authenticated
using (
  user_id = (select auth.uid())
  or (
    status = 'published'
    and (
      (
        visibility = 'public'
        and exists (
          select 1
          from public.profiles creator
          where creator.id = videos.user_id
            and (
              creator.is_private = false
              or creator.id = (select auth.uid())
              or exists (
                select 1
                from public.follows f
                where f.follower_id = (select auth.uid())
                  and f.following_id = creator.id
              )
            )
        )
      )
      or (
        visibility = 'followers'
        and exists (
          select 1
          from public.follows f
          where f.follower_id = (select auth.uid())
            and f.following_id = videos.user_id
        )
      )
    )
  )
);

comment on policy "Published videos respect creator privacy" on public.videos is
'Published public videos from private creators are visible only to the creator and their followers; followers-only videos require a follow relationship.';
