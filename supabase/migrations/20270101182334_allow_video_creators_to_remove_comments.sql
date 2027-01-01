create or replace function private.validate_comment_update()
returns trigger
language plpgsql
security invoker
set search_path = ''
as $$
declare
  creator_id uuid;
begin
  if new.body is distinct from old.body
     and old.user_id is distinct from (select auth.uid()) then
    raise exception 'You can only edit your own comment.';
  end if;

  if new.is_deleted is distinct from old.is_deleted
     and old.user_id is distinct from (select auth.uid()) then
    select v.user_id into creator_id
    from public.videos v
    where v.id = old.video_id;

    if creator_id is distinct from (select auth.uid()) then
      raise exception 'Only the comment author or video creator can remove this comment.';
    end if;
  end if;

  if new.is_pinned is distinct from old.is_pinned then
    select v.user_id into creator_id
    from public.videos v
    where v.id = old.video_id;

    if creator_id is distinct from (select auth.uid()) then
      raise exception 'Only the video creator can pin or unpin comments.';
    end if;
  end if;

  return new;
end;
$$;

revoke all on function private.validate_comment_update() from public, anon, authenticated;
