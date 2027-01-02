-- Track which active stories each signed-in viewer has opened.
create table if not exists public.creator_story_views (
  story_id uuid not null references public.creator_stories(id) on delete cascade,
  viewer_id uuid not null references public.profiles(id) on delete cascade,
  viewed_at timestamptz not null default now(),
  primary key (story_id, viewer_id)
);

create index if not exists creator_story_views_viewer_idx
  on public.creator_story_views(viewer_id, viewed_at desc);

alter table public.creator_story_views enable row level security;
revoke all on public.creator_story_views from anon, authenticated;
grant select, insert on public.creator_story_views to authenticated;

drop policy if exists "Viewers read their own story views" on public.creator_story_views;
create policy "Viewers read their own story views"
on public.creator_story_views for select to authenticated
using (
  viewer_id = (select auth.uid())
  or exists (
    select 1 from public.creator_stories s
    where s.id = story_id and s.user_id = (select auth.uid())
  )
);

drop policy if exists "Viewers record their own story views" on public.creator_story_views;
create policy "Viewers record their own story views"
on public.creator_story_views for insert to authenticated
with check (
  viewer_id = (select auth.uid())
  and exists (
    select 1 from public.creator_stories s
    where s.id = story_id
      and s.user_id <> (select auth.uid())
      and s.expires_at > now()
  )
);

-- The app already accepts short videos for stories; align the bucket with that
-- supported flow and its existing 50 MB client-side limit.
update storage.buckets
set file_size_limit = 52428800,
    allowed_mime_types = array['image/jpeg','image/png','image/webp','video/mp4','video/webm']
where id = 'story-media';
