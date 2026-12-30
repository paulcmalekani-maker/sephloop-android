-- Creator profile expansion: profile media, reposts, playlists, stories/highlights and analytics.
alter table public.profiles
  add column if not exists cover_url text,
  add column if not exists profile_link text;

create table if not exists public.video_reposts (
  user_id uuid not null references public.profiles(id) on delete cascade,
  video_id uuid not null references public.videos(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (user_id, video_id)
);
create index if not exists video_reposts_user_created_idx
  on public.video_reposts(user_id, created_at desc);
create index if not exists video_reposts_video_idx on public.video_reposts(video_id);

create table if not exists public.creator_playlists (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references public.profiles(id) on delete cascade,
  title text not null check (char_length(title) between 1 and 60),
  description text,
  is_public boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists creator_playlists_user_idx
  on public.creator_playlists(user_id, created_at desc);

create table if not exists public.creator_playlist_videos (
  playlist_id uuid not null references public.creator_playlists(id) on delete cascade,
  video_id uuid not null references public.videos(id) on delete cascade,
  position integer not null default 0,
  created_at timestamptz not null default now(),
  primary key (playlist_id, video_id)
);
create index if not exists creator_playlist_videos_order_idx
  on public.creator_playlist_videos(playlist_id, position, created_at);

create table if not exists public.creator_stories (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references public.profiles(id) on delete cascade,
  media_url text not null,
  caption text,
  expires_at timestamptz not null default (now() + interval '24 hours'),
  created_at timestamptz not null default now()
);
create index if not exists creator_stories_user_created_idx
  on public.creator_stories(user_id, created_at desc);

create table if not exists public.creator_story_highlights (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references public.profiles(id) on delete cascade,
  title text not null check (char_length(title) between 1 and 40),
  cover_url text,
  created_at timestamptz not null default now()
);
create table if not exists public.creator_story_highlight_items (
  highlight_id uuid not null references public.creator_story_highlights(id) on delete cascade,
  story_id uuid not null references public.creator_stories(id) on delete cascade,
  position integer not null default 0,
  primary key (highlight_id, story_id)
);
create index if not exists creator_story_highlights_user_idx
  on public.creator_story_highlights(user_id, created_at desc);

create table if not exists public.profile_views (
  id uuid primary key default gen_random_uuid(),
  profile_id uuid not null references public.profiles(id) on delete cascade,
  viewer_id uuid references public.profiles(id) on delete set null,
  session_id text,
  created_at timestamptz not null default now(),
  check (viewer_id is not null or session_id is not null)
);
create index if not exists profile_views_profile_created_idx
  on public.profile_views(profile_id, created_at desc);

alter table public.video_reposts enable row level security;
alter table public.creator_playlists enable row level security;
alter table public.creator_playlist_videos enable row level security;
alter table public.creator_stories enable row level security;
alter table public.creator_story_highlights enable row level security;
alter table public.creator_story_highlight_items enable row level security;
alter table public.profile_views enable row level security;

grant select, insert, delete on public.video_reposts to authenticated;
grant select, insert, update, delete on public.creator_playlists to authenticated;
grant select, insert, delete on public.creator_playlist_videos to authenticated;
grant select, insert, delete on public.creator_stories to authenticated;
grant select, insert, update, delete on public.creator_story_highlights to authenticated;
grant select, insert, delete on public.creator_story_highlight_items to authenticated;
grant select, insert on public.profile_views to authenticated;

create policy "Reposts are visible when the video is visible" on public.video_reposts
for select to authenticated using (
  exists (select 1 from public.videos v where v.id = video_id and v.status = 'published'
    and (v.visibility = 'public' or v.user_id = (select auth.uid())
      or (v.visibility = 'followers' and exists (
        select 1 from public.follows f where f.follower_id = (select auth.uid())
          and f.following_id = v.user_id
      ))))
);
create policy "Users manage their own reposts" on public.video_reposts
for insert to authenticated with check ((select auth.uid()) = user_id);
create policy "Users remove their own reposts" on public.video_reposts
for delete to authenticated using ((select auth.uid()) = user_id);

create policy "Public playlists or owner can read" on public.creator_playlists
for select to authenticated using (is_public or user_id = (select auth.uid()));
create policy "Owners create playlists" on public.creator_playlists
for insert to authenticated with check (user_id = (select auth.uid()));
create policy "Owners update playlists" on public.creator_playlists
for update to authenticated using (user_id = (select auth.uid()))
with check (user_id = (select auth.uid()));
create policy "Owners delete playlists" on public.creator_playlists
for delete to authenticated using (user_id = (select auth.uid()));

create policy "Playlist videos follow playlist visibility" on public.creator_playlist_videos
for select to authenticated using (
  exists (select 1 from public.creator_playlists p where p.id = playlist_id
    and (p.is_public or p.user_id = (select auth.uid())))
);
create policy "Owners manage playlist videos" on public.creator_playlist_videos
for all to authenticated using (
  exists (select 1 from public.creator_playlists p where p.id = playlist_id
    and p.user_id = (select auth.uid()))
) with check (
  exists (select 1 from public.creator_playlists p where p.id = playlist_id
    and p.user_id = (select auth.uid()))
);

create policy "Stories visible to owner or active public story" on public.creator_stories
for select to authenticated using (
  user_id = (select auth.uid()) or expires_at > now()
);
create policy "Owners create stories" on public.creator_stories
for insert to authenticated with check (user_id = (select auth.uid()));
create policy "Owners delete stories" on public.creator_stories
for delete to authenticated using (user_id = (select auth.uid()));

create policy "Highlights visible to owner or public" on public.creator_story_highlights
for select to authenticated using (true);
create policy "Owners manage highlights" on public.creator_story_highlights
for all to authenticated using (user_id = (select auth.uid()))
with check (user_id = (select auth.uid()));
create policy "Highlight items visible with highlight" on public.creator_story_highlight_items
for select to authenticated using (
  exists (select 1 from public.creator_story_highlights h where h.id = highlight_id)
);
create policy "Owners manage highlight items" on public.creator_story_highlight_items
for all to authenticated using (
  exists (select 1 from public.creator_story_highlights h where h.id = highlight_id
    and h.user_id = (select auth.uid()))
) with check (
  exists (select 1 from public.creator_story_highlights h where h.id = highlight_id
    and h.user_id = (select auth.uid()))
);

create policy "Profile owners can read profile view analytics" on public.profile_views
for select to authenticated using (profile_id = (select auth.uid()));
create policy "Signed in viewers can record profile views" on public.profile_views
for insert to authenticated with check (
  viewer_id = (select auth.uid()) and profile_id <> (select auth.uid())
);

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('profile-media', 'profile-media', true, 10485760,
  array['image/jpeg','image/png','image/webp'])
on conflict (id) do update set public = true, file_size_limit = 10485760,
  allowed_mime_types = array['image/jpeg','image/png','image/webp'];

create policy "Profile owners upload their media" on storage.objects
for insert to authenticated with check (
  bucket_id = 'profile-media' and (storage.foldername(name))[1] = (select auth.uid()::text)
);
create policy "Profile owners update their media" on storage.objects
for update to authenticated using (
  bucket_id = 'profile-media' and (storage.foldername(name))[1] = (select auth.uid()::text)
) with check (
  bucket_id = 'profile-media' and (storage.foldername(name))[1] = (select auth.uid()::text)
);
create policy "Profile owners delete their media" on storage.objects
for delete to authenticated using (
  bucket_id = 'profile-media' and (storage.foldername(name))[1] = (select auth.uid()::text)
);
