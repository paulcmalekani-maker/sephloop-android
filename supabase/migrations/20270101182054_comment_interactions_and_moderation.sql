alter table public.comments
  add column if not exists like_count bigint not null default 0
    check (like_count >= 0),
  add column if not exists is_pinned boolean not null default false;

create table if not exists public.comment_likes (
  comment_id uuid not null references public.comments(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (comment_id, user_id)
);

create index if not exists comment_likes_user_idx
  on public.comment_likes(user_id, comment_id);

alter table public.comment_likes enable row level security;
revoke all on public.comment_likes from anon, authenticated;
grant select, insert, delete on public.comment_likes to authenticated;

drop policy if exists "Users read their own comment likes" on public.comment_likes;
create policy "Users read their own comment likes"
on public.comment_likes for select to authenticated
using ((select auth.uid()) = user_id);

drop policy if exists "Users like comments as themselves" on public.comment_likes;
create policy "Users like comments as themselves"
on public.comment_likes for insert to authenticated
with check (
  (select auth.uid()) = user_id
  and exists (
    select 1 from public.comments c
    where c.id = comment_id and c.is_deleted = false
  )
);

drop policy if exists "Users remove their own comment likes" on public.comment_likes;
create policy "Users remove their own comment likes"
on public.comment_likes for delete to authenticated
using ((select auth.uid()) = user_id);

create or replace function private.bump_comment_like_count()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if tg_op = 'INSERT' then
    update public.comments
      set like_count = like_count + 1
      where id = new.comment_id and is_deleted = false;
    return new;
  elsif tg_op = 'DELETE' then
    update public.comments
      set like_count = greatest(0, like_count - 1)
      where id = old.comment_id;
    return old;
  end if;
  return null;
end;
$$;

revoke all on function private.bump_comment_like_count() from public, anon, authenticated;
drop trigger if exists comment_likes_count on public.comment_likes;
create trigger comment_likes_count
after insert or delete on public.comment_likes
for each row execute function private.bump_comment_like_count();

create table if not exists public.comment_reports (
  id uuid primary key default gen_random_uuid(),
  comment_id uuid not null references public.comments(id) on delete cascade,
  reporter_id uuid not null references public.profiles(id) on delete cascade,
  reason text not null check (reason in (
    'spam', 'harassment', 'hate', 'violence', 'sexual_content', 'misinformation', 'other'
  )),
  details text check (details is null or char_length(details) <= 1000),
  status text not null default 'pending' check (status in ('pending', 'reviewed', 'dismissed', 'actioned')),
  created_at timestamptz not null default now(),
  unique (comment_id, reporter_id)
);

create index if not exists comment_reports_status_created_idx
  on public.comment_reports(status, created_at desc);

alter table public.comment_reports enable row level security;
revoke all on public.comment_reports from anon, authenticated;
grant insert on public.comment_reports to authenticated;

drop policy if exists "Users report comments as themselves" on public.comment_reports;
create policy "Users report comments as themselves"
on public.comment_reports for insert to authenticated
with check (
  (select auth.uid()) = reporter_id
  and exists (
    select 1 from public.comments c
    where c.id = comment_id and c.is_deleted = false
  )
);

create unique index if not exists comments_one_pinned_per_video_idx
  on public.comments(video_id)
  where is_pinned = true and is_deleted = false;

create or replace function public.set_comment_pinned(
  p_comment_id uuid,
  p_is_pinned boolean
)
returns void
language plpgsql
security definer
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
  actor_id uuid;
begin
  if tg_table_name = 'follows' then
    recipient := new.following_id;
    actor_id := new.follower_id;
    event_kind := 'follow';
  elsif tg_table_name = 'video_likes' then
    select v.user_id into recipient
    from public.videos v where v.id = new.video_id;
    actor_id := new.user_id;
    event_kind := 'like';
    target_video := new.video_id;
  elsif tg_table_name = 'comments' then
    if new.is_deleted then return new; end if;
    actor_id := new.user_id;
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
