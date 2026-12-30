-- Follow rows use follower_id, unlike likes/comments which use user_id.
-- Keep the social notification trigger compatible with each source table.
create or replace function private.create_social_notification()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  recipient uuid;
  actor_id uuid;
  actor_name text;
  actor_label text;
  event_kind text;
  target_video uuid;
  target_comment uuid;
begin
  if tg_table_name = 'follows' then
    recipient := new.following_id;
    actor_id := new.follower_id;
    event_kind := 'follow';
  elsif tg_table_name = 'video_likes' then
    actor_id := new.user_id;
    select v.user_id into recipient
    from public.videos v where v.id = new.video_id;
    event_kind := 'like';
    target_video := new.video_id;
  elsif tg_table_name = 'comments' then
    actor_id := new.user_id;
    if new.is_deleted then return new; end if;
    target_video := new.video_id;
    target_comment := new.id;
    if new.parent_id is not null then
      select c.user_id into recipient
      from public.comments c where c.id = new.parent_id;
      event_kind := 'reply';
    else
      select v.user_id into recipient
      from public.videos v where v.id = new.video_id;
      event_kind := 'comment';
    end if;
  else
    return new;
  end if;

  if recipient is null or recipient = actor_id then
    return new;
  end if;

  select p.username, p.display_name
  into actor_name, actor_label
  from public.profiles p
  where p.id = actor_id;

  insert into public.notifications(
    recipient_id, actor_id, actor_username, actor_display_name,
    kind, video_id, comment_id
  )
  values (
    recipient, actor_id, actor_name, actor_label,
    event_kind, target_video, target_comment
  );

  return new;
end;
$$;

revoke all on function private.create_social_notification() from public, anon, authenticated;