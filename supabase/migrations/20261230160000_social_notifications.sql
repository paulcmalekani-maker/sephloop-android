create table if not exists public.notifications (
  id uuid primary key default gen_random_uuid(),
  recipient_id uuid not null references auth.users(id) on delete cascade,
  actor_id uuid references auth.users(id) on delete set null,
  actor_username text,
  actor_display_name text,
  kind text not null check (kind in ('follow','like','comment','reply')),
  video_id uuid references public.videos(id) on delete cascade,
  comment_id uuid references public.comments(id) on delete cascade,
  created_at timestamptz not null default now(),
  read_at timestamptz,
  constraint notifications_not_self check (actor_id is null or actor_id <> recipient_id)
);

create index if not exists notifications_recipient_created_idx
  on public.notifications(recipient_id, created_at desc, id desc);
create index if not exists notifications_unread_idx
  on public.notifications(recipient_id, created_at desc)
  where read_at is null;

alter table public.notifications enable row level security;
revoke all on public.notifications from anon, authenticated;
grant select, update on public.notifications to authenticated;

drop policy if exists "Users read their own notifications" on public.notifications;
create policy "Users read their own notifications"
on public.notifications for select to authenticated
using ((select auth.uid()) = recipient_id);

drop policy if exists "Users mark their own notifications read" on public.notifications;
create policy "Users mark their own notifications read"
on public.notifications for update to authenticated
using ((select auth.uid()) = recipient_id)
with check ((select auth.uid()) = recipient_id);

create or replace function private.create_social_notification()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  recipient uuid;
  actor_name text;
  actor_label text;
  event_kind text;
  target_video uuid;
  target_comment uuid;
begin
  if tg_table_name = 'follows' then
    recipient := new.following_id;
    event_kind := 'follow';
  elsif tg_table_name = 'video_likes' then
    select v.user_id into recipient
    from public.videos v where v.id = new.video_id;
    event_kind := 'like';
    target_video := new.video_id;
  elsif tg_table_name = 'comments' then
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

  if recipient is null or recipient = new.user_id then
    return new;
  end if;

  select p.username, p.display_name
  into actor_name, actor_label
  from public.profiles p
  where p.id = new.user_id;

  insert into public.notifications(
    recipient_id, actor_id, actor_username, actor_display_name,
    kind, video_id, comment_id
  )
  values (
    recipient, new.user_id, actor_name, actor_label,
    event_kind, target_video, target_comment
  );

  return new;
end;
$$;

revoke all on function private.create_social_notification() from public, anon, authenticated;

drop trigger if exists follows_notify on public.follows;
create trigger follows_notify
after insert on public.follows
for each row execute function private.create_social_notification();

drop trigger if exists video_likes_notify on public.video_likes;
create trigger video_likes_notify
after insert on public.video_likes
for each row execute function private.create_social_notification();

drop trigger if exists comments_notify on public.comments;
create trigger comments_notify
after insert on public.comments
for each row execute function private.create_social_notification();
