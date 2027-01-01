-- Run against a disposable branch or hosted project after migrations.
-- These assertions are read-only and fail fast when a key boundary regresses.
do $$
declare
  exposed_without_rls text;
begin
  select string_agg(c.relname, ', ' order by c.relname)
  into exposed_without_rls
  from pg_class c
  join pg_namespace n on n.oid = c.relnamespace
  where n.nspname = 'public'
    and c.relkind = 'r'
    and not c.relrowsecurity;

  if exposed_without_rls is not null then
    raise exception 'Public tables without RLS: %', exposed_without_rls;
  end if;


  if to_regclass('public.video_processing_jobs') is not null
     or to_regclass('public.video_download_assets') is not null then
    raise exception 'Retired media-processing and watermarked-download tables must not exist.';
  end if;

  if to_regprocedure('public.claim_video_processing_job()') is not null
     or to_regprocedure('public.complete_video_processing_job(uuid,text,text)') is not null
     or to_regprocedure('public.fail_video_processing_job(uuid,text,boolean)') is not null then
    raise exception 'Retired FFmpeg processing RPCs must not exist.';
  end if;

  if not exists (
    select 1 from information_schema.columns
    where table_schema = 'public' and table_name = 'videos' and column_name = 'media_type'
  ) or not exists (
    select 1 from pg_constraint
    where conrelid = 'public.videos'::regclass and conname = 'videos_media_type_check'
  ) then
    raise exception 'Video and photo post media types must be enforced by the database.';
  end if;

  if exists (
    select 1 from pg_constraint
    where conrelid = 'public.storage_objects'::regclass
      and pg_get_constraintdef(oid) ilike '%video_download_watermarked%'
  ) then
    raise exception 'Watermarked download storage objects must not be supported.';
  end if;
  if has_table_privilege('authenticated', 'public.videos', 'insert')
     or has_table_privilege('authenticated', 'public.videos', 'update')
     or has_table_privilege('authenticated', 'public.videos', 'delete') then
    raise exception 'Video rows and lifecycle fields must be written only by trusted backend services.';
  end if;


  if not has_function_privilege('authenticated', 'public.record_video_view(uuid)', 'execute')
     or has_function_privilege('anon', 'public.record_video_view(uuid)', 'execute') then
    raise exception 'Video view recording must be authenticated only.';
  end if;

  if not exists (
    select 1 from pg_trigger
    where tgname = 'follows_notify' and not tgisinternal
  ) or not exists (
    select 1 from pg_trigger
    where tgname = 'video_likes_notify' and not tgisinternal
  ) or not exists (
    select 1 from pg_trigger
    where tgname = 'comments_notify' and not tgisinternal
  ) then
    raise exception 'Social notification triggers are incomplete.';
  end if;

  if not exists (
    select 1
    from pg_policies
    where schemaname = 'public'
      and tablename = 'videos'
      and policyname = 'Published videos respect creator privacy'
      and qual like '%is_private%'
      and qual like '%follows%'
  ) then
    raise exception 'Private creator video visibility policy is missing or incomplete.';
  end if;

  if not exists (
    select 1 from pg_class c
    join pg_namespace n on n.oid = c.relnamespace
    where n.nspname = 'public'
      and c.relname = 'follow_requests'
      and c.relrowsecurity
  ) then
    raise exception 'Follow requests must have RLS enabled.';
  end if;

  if has_table_privilege('anon', 'public.follow_requests', 'select')
     or has_table_privilege('anon', 'public.follow_requests', 'insert')
     or not has_table_privilege('authenticated', 'public.follow_requests', 'select') then
    raise exception 'Follow requests must be private to authenticated participants.';
  end if;

  if not exists (
    select 1 from pg_policies
    where schemaname = 'public'
      and tablename = 'follows'
      and policyname = 'Users follow public accounts from their own account'
      and with_check like '%is_private%'
  ) then
    raise exception 'Direct follow inserts must be limited to public accounts.';
  end if;

  if not exists (
    select 1 from pg_trigger
    where tgname = 'follow_requests_accept' and not tgisinternal
  ) then
    raise exception 'Accepting a private follow request must create a follow relationship.';
  end if;

  if has_function_privilege('anon', 'private.apply_accepted_follow_request()', 'execute')
     or has_function_privilege('authenticated', 'private.apply_accepted_follow_request()', 'execute') then
    raise exception 'Follow request acceptance trigger must not be directly callable by app roles.';
  end if;

  if position('new.follower_id' in pg_get_functiondef('private.create_social_notification()'::regprocedure)) = 0 then
    raise exception 'Follow notifications must use follows.follower_id as the actor.';
  end if;

  if not exists (
    select 1 from pg_policies
    where schemaname = 'public'
      and tablename = 'video_views'
      and policyname = 'Users can update their own view progress'
      and cmd = 'UPDATE'
  ) then
    raise exception 'Watch progress updates must be restricted to the viewer own rows.';
  end if;

  if not has_function_privilege('authenticated', 'public.record_video_watch(uuid,numeric,boolean)', 'execute')
     or has_function_privilege('anon', 'public.record_video_watch(uuid,numeric,boolean)', 'execute') then
    raise exception 'Watch progress recording must be authenticated only.';
  end if;

  if not exists (
    select 1
    from pg_proc p
    join pg_namespace n on n.oid = p.pronamespace
    where n.nspname = 'public'
      and p.proname = 'get_personalized_video_feed'
      and not p.prosecdef
  ) then
    raise exception 'Personalized feed ranking must execute as the authenticated caller, not as a definer.';
  end if;

  if has_function_privilege('anon', 'public.get_personalized_video_feed(integer,numeric,timestamp with time zone,uuid)', 'execute')
     or not has_function_privilege('authenticated', 'public.get_personalized_video_feed(integer,numeric,timestamp with time zone,uuid)', 'execute') then
    raise exception 'Personalized feed ranking must be callable only by authenticated users.';
  end if;

  if not exists (
    select 1 from pg_class c
    join pg_namespace n on n.oid = c.relnamespace
    where n.nspname = 'public'
      and c.relname = 'notifications'
      and c.relrowsecurity
  ) then
    raise exception 'Notifications table must have RLS enabled.';
  end if;

  if has_table_privilege('anon', 'public.notifications', 'select')
     or has_table_privilege('anon', 'public.notifications', 'insert')
     or has_table_privilege('authenticated', 'public.notifications', 'insert') then
    raise exception 'Notification rows must not be directly readable by anon or directly inserted by clients.';
  end if;

  if not exists (
    select 1 from pg_policies
    where schemaname = 'public'
      and tablename = 'creator_playlists'
      and policyname = 'Playlists respect creator privacy'
      and cmd = 'SELECT'
      and roles @> ARRAY['anon']::name[]
      and qual like '%is_private%'
  ) or not exists (
    select 1 from pg_policies
    where schemaname = 'public'
      and tablename = 'creator_stories'
      and policyname = 'Stories respect creator privacy and highlights'
      and cmd = 'SELECT'
      and roles @> ARRAY['anon']::name[]
      and qual like '%is_private%'
      and qual like '%expires_at%'
  ) or not exists (
    select 1 from pg_policies
    where schemaname = 'public'
      and tablename = 'creator_story_highlights'
      and policyname = 'Highlights respect creator privacy'
      and cmd = 'SELECT'
      and roles @> ARRAY['anon']::name[]
      and qual like '%is_private%'
  ) then
    raise exception 'Guest public creator content policies are missing or do not respect profile privacy.';
  end if;

  if not exists (
    select 1 from pg_policies
    where schemaname = 'storage'
      and tablename = 'objects'
      and policyname = 'Story media follows profile privacy'
      and cmd = 'SELECT'
      and roles @> ARRAY['anon']::name[]
      and qual like '%storage_key%'
      and qual like '%expires_at%'
  ) then
    raise exception 'Guest story media must be limited to active or highlighted content on public profiles.';
  end if;

  if exists (
    select 1 from pg_policies
    where schemaname = 'public'
      and tablename in ('follows', 'video_likes', 'comments', 'bookmarks')
      and roles @> ARRAY['anon']::name[]
      and cmd in ('INSERT', 'UPDATE', 'DELETE')
  ) then
    raise exception 'Guest users must not be allowed to create or change social interactions.';
  end if;
end;
$;
