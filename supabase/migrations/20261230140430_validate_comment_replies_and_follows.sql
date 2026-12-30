alter table public.follows
  add constraint follows_not_self_check check (follower_id <> following_id);

alter table public.comments
  add constraint comments_body_length_check
  check (char_length(btrim(body)) between 1 and 2000);

create or replace function private.validate_comment_parent()
returns trigger
language plpgsql
security invoker
set search_path = ''
as $$
declare
  parent_video_id uuid;
begin
  if new.parent_id is null then
    return new;
  end if;

  select c.video_id into parent_video_id
  from public.comments c
  where c.id = new.parent_id
    and c.is_deleted = false;

  if parent_video_id is null or parent_video_id <> new.video_id then
    raise exception 'Reply target must be an active comment on the same video.';
  end if;

  return new;
end;
$$;

revoke all on function private.validate_comment_parent() from public, anon, authenticated;
drop trigger if exists comments_validate_parent on public.comments;
create trigger comments_validate_parent
before insert or update of parent_id, video_id on public.comments
for each row execute function private.validate_comment_parent();
