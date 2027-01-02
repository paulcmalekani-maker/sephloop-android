create extension if not exists pg_trgm with schema extensions;
alter table public.hashtags add column if not exists is_official boolean not null default false, add column if not exists description text, add column if not exists category text;
create unique index if not exists hashtags_tag_lower_unique on public.hashtags (lower(tag));
create index if not exists video_hashtags_hashtag_video_idx on public.video_hashtags (hashtag_id, video_id);
create index if not exists videos_caption_trgm_idx on public.videos using gin (caption extensions.gin_trgm_ops);
create or replace function private.sync_video_hashtags() returns trigger language plpgsql security definer set search_path = '' as $$
declare item text; normalized text; tag_id uuid;
begin
 if tg_op = 'UPDATE' then
  if new.caption is not distinct from old.caption and new.status = old.status then return new; end if;
  delete from public.video_hashtags where video_id = new.id;
 end if;
 if new.caption is null or new.status <> 'published' then return new; end if;
 for item in select distinct m[1] from regexp_matches(new.caption, '#([[:alnum:]_]{1,50})', 'g') as m loop
  normalized := lower(item);
  insert into public.hashtags(tag) values(normalized) on conflict (lower(tag)) do nothing;
  select id into tag_id from public.hashtags where lower(tag)=normalized limit 1;
  if tag_id is not null then insert into public.video_hashtags(video_id,hashtag_id) values(new.id,tag_id) on conflict do nothing; end if;
 end loop;
 return new;
end $$;
revoke all on function private.sync_video_hashtags() from public, anon, authenticated;
drop trigger if exists videos_sync_hashtags on public.videos;
create trigger videos_sync_hashtags after insert or update of caption,status on public.videos for each row execute function private.sync_video_hashtags();
do $$ declare v record; item text; normalized text; tag_id uuid; begin
 for v in select id,caption from public.videos where status='published' and caption is not null loop
  for item in select distinct m[1] from regexp_matches(v.caption,'#([[:alnum:]_]{1,50})','g') as m loop
   normalized:=lower(item); insert into public.hashtags(tag) values(normalized) on conflict (lower(tag)) do nothing;
   select id into tag_id from public.hashtags where lower(tag)=normalized limit 1;
   if tag_id is not null then insert into public.video_hashtags(video_id,hashtag_id) values(v.id,tag_id) on conflict do nothing; end if;
  end loop;
 end loop;
end $$;
insert into public.hashtags(tag,is_official,category,description) values
('sephloop',true,'brand','The official SephLoop community.'),
('sephloopzambia',true,'brand','SephLoop creators and stories from Zambia.'),
('sephloopafrica',true,'brand','African creators on SephLoop.'),
('sephloopcreators',true,'creators','Meet and support SephLoop creators.'),
('sephlooptrending',true,'discovery','Discover what is trending on SephLoop.'),
('sephloopmoments',true,'community','Share memorable SephLoop moments.'),
('sephloopcomedy',true,'entertainment','Comedy and funny moments on SephLoop.'),
('sephloopmusic',true,'music','Music and performances on SephLoop.'),
('sephloopdance',true,'entertainment','Dance videos on SephLoop.'),
('sephloopdiscover',true,'discovery','Discover new videos and creators on SephLoop.')
on conflict (lower(tag)) do update set is_official=excluded.is_official,category=excluded.category,description=excluded.description;
alter table public.hashtags enable row level security;
alter table public.video_hashtags enable row level security;
drop policy if exists "Hashtags are public" on public.hashtags;
create policy "Hashtags are public" on public.hashtags for select to anon,authenticated using(true);
drop policy if exists "Video hashtags are public for published videos" on public.video_hashtags;
create policy "Video hashtags are public for published videos" on public.video_hashtags for select to anon,authenticated using(exists(select 1 from public.videos v where v.id=video_hashtags.video_id and v.status='published' and v.visibility='public'));
grant select on public.hashtags,public.video_hashtags to anon,authenticated;
create or replace view public.hashtag_directory with (security_invoker=true) as
select h.id,h.tag,h.is_official,h.category,h.description,count(distinct v.id)::bigint video_count,coalesce(sum(v.view_count),0)::bigint view_count
from public.hashtags h left join public.video_hashtags vh on vh.hashtag_id=h.id left join public.videos v on v.id=vh.video_id and v.status='published' and v.visibility='public'
group by h.id,h.tag,h.is_official,h.category,h.description;
grant select on public.hashtag_directory to anon,authenticated;
create or replace function public.search_hashtags(p_query text default '',p_limit integer default 30) returns setof public.hashtag_directory language sql stable security invoker set search_path='' as $$
select d.* from public.hashtag_directory d where coalesce(p_query,'')='' or d.tag ilike trim(leading '#' from p_query)||'%'
order by d.is_official desc,d.video_count desc,d.tag asc limit least(greatest(coalesce(p_limit,30),1),100); $$;
grant execute on function public.search_hashtags(text,integer) to anon,authenticated;
create or replace function public.get_hashtag_videos(p_tag text,p_limit integer default 20,p_offset integer default 0) returns setof public.videos language sql stable security invoker set search_path='' as $$
select v.* from public.videos v join public.video_hashtags vh on vh.video_id=v.id join public.hashtags h on h.id=vh.hashtag_id
where lower(h.tag)=lower(trim(leading '#' from p_tag)) and v.status='published' and v.visibility='public'
order by v.created_at desc,v.id desc limit least(greatest(coalesce(p_limit,20),1),50) offset greatest(coalesce(p_offset,0),0); $$;
grant execute on function public.get_hashtag_videos(text,integer,integer) to anon,authenticated;
