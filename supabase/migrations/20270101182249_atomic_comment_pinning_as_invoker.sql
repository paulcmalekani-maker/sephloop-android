create or replace function public.set_comment_pinned(
  p_comment_id uuid,
  p_is_pinned boolean
)
returns void
language plpgsql
security invoker
set search_path = ''
as $$
declare
  target_video_id uuid;
  creator_id uuid;
begin
  if (select auth.uid()) is null then
    raise exception 'You must be signed in to pin a comment.';
  end if;

  select c.video_id into target_video_id
  from public.comments c
  where c.id = p_comment_id and c.is_deleted = false;

  if target_video_id is null then
    raise exception 'This comment is no longer available.';
  end if;

  select v.user_id into creator_id
  from public.videos v
  where v.id = target_video_id;

  if creator_id is distinct from (select auth.uid()) then
    raise exception 'Only the video creator can pin or unpin comments.';
  end if;

  if p_is_pinned then
    update public.comments
    set is_pinned = false
    where video_id = target_video_id and is_pinned = true;
  end if;

  update public.comments
  set is_pinned = p_is_pinned
  where id = p_comment_id and video_id = target_video_id;
end;
$$;

revoke all on function public.set_comment_pinned(uuid, boolean) from public, anon;
grant execute on function public.set_comment_pinned(uuid, boolean) to authenticated;
