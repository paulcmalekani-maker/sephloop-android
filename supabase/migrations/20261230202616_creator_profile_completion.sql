alter table public.creator_stories add column if not exists media_type text not null default 'image' check (media_type in ('image','video'));
alter table public.creator_playlists add column if not exists updated_at timestamptz not null default now();
create index if not exists creator_story_highlight_items_order_idx on public.creator_story_highlight_items(highlight_id, position);
create table if not exists public.creator_analytics_daily (
 user_id uuid not null references public.profiles(id) on delete cascade,
 day date not null, video_views bigint not null default 0, video_likes bigint not null default 0,
 profile_views bigint not null default 0, new_followers bigint not null default 0,
 primary key(user_id,day)
);
create index if not exists creator_analytics_daily_day_idx on public.creator_analytics_daily(user_id,day desc);
alter table public.creator_analytics_daily enable row level security;
grant select on public.creator_analytics_daily to authenticated;
create policy "Creators read only their own daily analytics" on public.creator_analytics_daily for select to authenticated using(user_id=(select auth.uid()));
create or replace function private.record_creator_daily_metric()
returns trigger language plpgsql security definer set search_path = '' as $$
declare creator uuid; metric_day date := (now() at time zone 'UTC')::date;
begin
 if tg_table_name='video_views' then
  select v.user_id into creator from public.videos v where v.id=new.video_id;
  if creator is not null then insert into public.creator_analytics_daily(user_id,day,video_views) values(creator,metric_day,1)
   on conflict(user_id,day) do update set video_views=public.creator_analytics_daily.video_views+1; end if;
 elsif tg_table_name='video_likes' then
  select v.user_id into creator from public.videos v where v.id=new.video_id;
  if creator is not null then insert into public.creator_analytics_daily(user_id,day,video_likes) values(creator,metric_day,1)
   on conflict(user_id,day) do update set video_likes=public.creator_analytics_daily.video_likes+1; end if;
 elsif tg_table_name='profile_views' then
  insert into public.creator_analytics_daily(user_id,day,profile_views) values(new.profile_id,metric_day,1)
   on conflict(user_id,day) do update set profile_views=public.creator_analytics_daily.profile_views+1;
 elsif tg_table_name='follows' then
  insert into public.creator_analytics_daily(user_id,day,new_followers) values(new.following_id,metric_day,1)
   on conflict(user_id,day) do update set new_followers=public.creator_analytics_daily.new_followers+1;
 end if; return new;
end; $$;
revoke all on function private.record_creator_daily_metric() from public,anon,authenticated;
drop trigger if exists creator_daily_video_views on public.video_views;
create trigger creator_daily_video_views after insert on public.video_views for each row execute function private.record_creator_daily_metric();
drop trigger if exists creator_daily_video_likes on public.video_likes;
create trigger creator_daily_video_likes after insert on public.video_likes for each row execute function private.record_creator_daily_metric();
drop trigger if exists creator_daily_profile_views on public.profile_views;
create trigger creator_daily_profile_views after insert on public.profile_views for each row execute function private.record_creator_daily_metric();
drop trigger if exists creator_daily_followers on public.follows;
create trigger creator_daily_followers after insert on public.follows for each row execute function private.record_creator_daily_metric();
insert into storage.buckets(id,name,public,file_size_limit,allowed_mime_types)
values('story-media','story-media',false,52428800,array['image/jpeg','image/png','image/webp','video/mp4','video/webm'])
on conflict(id) do update set public=false,file_size_limit=52428800,allowed_mime_types=array['image/jpeg','image/png','image/webp','video/mp4','video/webm'];
drop policy if exists "Owners manage highlight items" on public.creator_story_highlight_items;
drop policy if exists "Owners insert highlight items" on public.creator_story_highlight_items;
create policy "Owners insert highlight items" on public.creator_story_highlight_items for insert to authenticated with check(exists(select 1 from public.creator_story_highlights h where h.id=highlight_id and h.user_id=(select auth.uid())));
drop policy if exists "Owners delete highlight items" on public.creator_story_highlight_items;
create policy "Owners delete highlight items" on public.creator_story_highlight_items for delete to authenticated using(exists(select 1 from public.creator_story_highlights h where h.id=highlight_id and h.user_id=(select auth.uid())));
