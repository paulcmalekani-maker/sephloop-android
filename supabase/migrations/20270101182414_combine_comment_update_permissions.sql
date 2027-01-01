drop policy if exists "Users update their own comments" on public.comments;
drop policy if exists "Video creators can pin comments" on public.comments;

create policy "Comment authors and video creators can update comments"
on public.comments for update to authenticated
using (
  (select auth.uid()) = user_id
  or exists (
    select 1 from public.videos v
    where v.id = comments.video_id
      and v.user_id = (select auth.uid())
  )
)
with check (
  (select auth.uid()) = user_id
  or exists (
    select 1 from public.videos v
    where v.id = comments.video_id
      and v.user_id = (select auth.uid())
  )
);
