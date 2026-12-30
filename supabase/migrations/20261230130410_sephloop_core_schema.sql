
create extension if not exists pgcrypto;

create table public.profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  username text not null unique check (char_length(username) between 3 and 30),
  display_name text,
  bio text,
  avatar_url text,
  country_code char(2) not null default 'ZM',
  preferred_language text not null default 'en',
  is_private boolean not null default false,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table public.videos (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references public.profiles(id) on delete cascade,
  caption text,
  storage_key text not null unique,
  playback_url text,
  thumbnail_key text,
  duration_seconds numeric(8,2) not null check (duration_seconds > 0 and duration_seconds <= 600),
  visibility text not null default 'public' check (visibility in ('public','followers','private')),
  status text not null default 'processing' check (status in ('processing','published','failed','removed')),
  country_code char(2) not null default 'ZM',
  language_code text,
  like_count bigint not null default 0 check (like_count >= 0),
  comment_count bigint not null default 0 check (comment_count >= 0),
  view_count bigint not null default 0 check (view_count >= 0),
  share_count bigint not null default 0 check (share_count >= 0),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table public.follows (
  follower_id uuid not null references public.profiles(id) on delete cascade,
  following_id uuid not null references public.profiles(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (follower_id, following_id),
  check (follower_id <> following_id)
);

create table public.video_likes (
  user_id uuid not null references public.profiles(id) on delete cascade,
  video_id uuid not null references public.videos(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (user_id, video_id)
);

create table public.comments (
  id uuid primary key default gen_random_uuid(),
  video_id uuid not null references public.videos(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  parent_id uuid references public.comments(id) on delete cascade,
  body text not null check (char_length(body) between 1 and 2000),
  is_deleted boolean not null default false,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table public.video_views (
  id uuid primary key default gen_random_uuid(),
  video_id uuid not null references public.videos(id) on delete cascade,
  user_id uuid references public.profiles(id) on delete set null,
  session_id text,
  watched_seconds numeric(8,2) not null default 0 check (watched_seconds >= 0),
  completed boolean not null default false,
  created_at timestamptz not null default now(),
  check (user_id is not null or session_id is not null)
);

create table public.bookmarks (
  user_id uuid not null references public.profiles(id) on delete cascade,
  video_id uuid not null references public.videos(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (user_id, video_id)
);

create table public.hashtags (
  id uuid primary key default gen_random_uuid(),
  tag text not null unique check (tag = lower(tag) and char_length(tag) between 1 and 100),
  created_at timestamptz not null default now()
);

create table public.video_hashtags (
  video_id uuid not null references public.videos(id) on delete cascade,
  hashtag_id uuid not null references public.hashtags(id) on delete cascade,
  primary key (video_id, hashtag_id)
);

create index profiles_country_idx on public.profiles(country_code);
create index videos_user_created_idx on public.videos(user_id, created_at desc);
create index videos_feed_idx on public.videos(status, visibility, created_at desc);
create index videos_country_feed_idx on public.videos(country_code, status, created_at desc);
create index follows_following_idx on public.follows(following_id);
create index video_likes_video_idx on public.video_likes(video_id);
create index comments_video_created_idx on public.comments(video_id, created_at desc);
create index comments_user_idx on public.comments(user_id);
create index video_views_video_created_idx on public.video_views(video_id, created_at desc);
create index video_views_user_idx on public.video_views(user_id);
create index bookmarks_video_idx on public.bookmarks(video_id);
create index video_hashtags_hashtag_idx on public.video_hashtags(hashtag_id);

create schema if not exists private;

create or replace function private.set_updated_at()
returns trigger language plpgsql set search_path = ''
as $$
begin
  new.updated_at = now();
  return new;
end;
$$;

create or replace function private.handle_new_user()
returns trigger language plpgsql security definer set search_path = ''
as $$
declare
  candidate text;
begin
  candidate := lower(coalesce(new.raw_user_meta_data ->> 'username', ''));
  if candidate !~ '^[a-z0-9_]{3,30}$' then
    candidate := 'user_' || substr(replace(new.id::text, '-', ''), 1, 12);
  end if;
  insert into public.profiles (id, username, display_name)
  values (new.id, candidate, nullif(new.raw_user_meta_data ->> 'display_name', ''))
  on conflict (id) do nothing;
  return new;
end;
$$;

create or replace function private.bump_video_engagement()
returns trigger language plpgsql security definer set search_path = ''
as $$
begin
  if tg_table_name = 'video_likes' then
    if tg_op = 'INSERT' then
      update public.videos set like_count = like_count + 1 where id = new.video_id;
      return new;
    else
      update public.videos set like_count = greatest(0, like_count - 1) where id = old.video_id;
      return old;
    end if;
  elsif tg_table_name = 'comments' then
    if tg_op = 'INSERT' then
      update public.videos set comment_count = comment_count + 1 where id = new.video_id;
      return new;
    else
      update public.videos set comment_count = greatest(0, comment_count - 1) where id = old.video_id;
      return old;
    end if;
  elsif tg_table_name = 'video_views' and tg_op = 'INSERT' then
    update public.videos set view_count = view_count + 1 where id = new.video_id;
    return new;
  end if;
  return null;
end;
$$;

revoke all on function private.set_updated_at() from public, anon, authenticated;
revoke all on function private.handle_new_user() from public, anon, authenticated;
revoke all on function private.bump_video_engagement() from public, anon, authenticated;

create trigger on_auth_user_created after insert on auth.users
for each row execute function private.handle_new_user();

create trigger profiles_set_updated_at before update on public.profiles
for each row execute function private.set_updated_at();
create trigger videos_set_updated_at before update on public.videos
for each row execute function private.set_updated_at();
create trigger comments_set_updated_at before update on public.comments
for each row execute function private.set_updated_at();

create trigger video_likes_engagement after insert or delete on public.video_likes
for each row execute function private.bump_video_engagement();
create trigger comments_engagement after insert or delete on public.comments
for each row execute function private.bump_video_engagement();
create trigger video_views_engagement after insert on public.video_views
for each row execute function private.bump_video_engagement();

alter table public.profiles enable row level security;
alter table public.videos enable row level security;
alter table public.follows enable row level security;
alter table public.video_likes enable row level security;
alter table public.comments enable row level security;
alter table public.video_views enable row level security;
alter table public.bookmarks enable row level security;
alter table public.hashtags enable row level security;
alter table public.video_hashtags enable row level security;

grant select on public.profiles to anon, authenticated;
grant update on public.profiles to authenticated;
grant select on public.videos to anon, authenticated;
grant insert, update, delete on public.videos to authenticated;
grant select, insert, delete on public.follows to authenticated;
grant select, insert, delete on public.video_likes to authenticated;
grant select, insert, update, delete on public.comments to authenticated;
grant insert on public.video_views to anon, authenticated;
grant select, insert, delete on public.bookmarks to authenticated;
grant select on public.hashtags to anon, authenticated;
grant select on public.video_hashtags to anon, authenticated;

create policy "Profiles are publicly readable" on public.profiles
for select to anon, authenticated using (true);
create policy "Users update their own profile" on public.profiles
for update to authenticated using ((select auth.uid()) = id)
with check ((select auth.uid()) = id);

create policy "Published public videos are visible" on public.videos
for select to anon, authenticated using (
  (status = 'published' and visibility = 'public')
  or (select auth.uid()) = user_id
  or (status = 'published' and visibility = 'followers' and exists (
    select 1 from public.follows f
    where f.follower_id = (select auth.uid()) and f.following_id = videos.user_id
  ))
);
create policy "Users upload their own videos" on public.videos
for insert to authenticated with check ((select auth.uid()) = user_id);
create policy "Users update their own videos" on public.videos
for update to authenticated using ((select auth.uid()) = user_id)
with check ((select auth.uid()) = user_id);
create policy "Users delete their own videos" on public.videos
for delete to authenticated using ((select auth.uid()) = user_id);

create policy "Follows are publicly readable" on public.follows
for select to anon, authenticated using (true);
create policy "Users follow from their own account" on public.follows
for insert to authenticated with check ((select auth.uid()) = follower_id);
create policy "Users unfollow from their own account" on public.follows
for delete to authenticated using ((select auth.uid()) = follower_id);

create policy "Likes are publicly readable" on public.video_likes
for select to anon, authenticated using (true);
create policy "Users like as themselves" on public.video_likes
for insert to authenticated with check ((select auth.uid()) = user_id);
create policy "Users remove their own likes" on public.video_likes
for delete to authenticated using ((select auth.uid()) = user_id);

create policy "Comments on visible videos are readable" on public.comments
for select to anon, authenticated using (
  exists (select 1 from public.videos v where v.id = comments.video_id
    and v.status = 'published' and (v.visibility = 'public'
      or v.user_id = (select auth.uid())
      or (v.visibility = 'followers' and exists (
        select 1 from public.follows f where f.follower_id = (select auth.uid())
        and f.following_id = v.user_id
      ))))
);
create policy "Users comment as themselves" on public.comments
for insert to authenticated with check ((select auth.uid()) = user_id);
create policy "Users update their own comments" on public.comments
for update to authenticated using ((select auth.uid()) = user_id)
with check ((select auth.uid()) = user_id);
create policy "Users delete their own comments" on public.comments
for delete to authenticated using ((select auth.uid()) = user_id);

create policy "Users can record views" on public.video_views
for insert to anon, authenticated with check (
  user_id is null or user_id = (select auth.uid())
);
create policy "Users can read their own views" on public.video_views
for select to authenticated using ((select auth.uid()) = user_id);

create policy "Users read their own bookmarks" on public.bookmarks
for select to authenticated using ((select auth.uid()) = user_id);
create policy "Users create their own bookmarks" on public.bookmarks
for insert to authenticated with check ((select auth.uid()) = user_id);
create policy "Users delete their own bookmarks" on public.bookmarks
for delete to authenticated using ((select auth.uid()) = user_id);

create policy "Hashtags are public" on public.hashtags
for select to anon, authenticated using (true);
create policy "Video hashtags are public for published videos" on public.video_hashtags
for select to anon, authenticated using (exists (
  select 1 from public.videos v where v.id = video_hashtags.video_id
  and v.status = 'published' and v.visibility = 'public'
));
