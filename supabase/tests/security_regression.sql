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

  if has_function_privilege('anon', 'public.claim_video_processing_job()', 'execute')
     or has_function_privilege('authenticated', 'public.claim_video_processing_job()', 'execute') then
    raise exception 'App roles must not claim video processing jobs.';
  end if;

  if not has_function_privilege('service_role', 'public.claim_video_processing_job()', 'execute') then
    raise exception 'Service role must be able to claim video processing jobs.';
  end if;

  if has_table_privilege('authenticated', 'public.videos', 'insert')
     or has_table_privilege('authenticated', 'public.videos', 'update')
     or has_table_privilege('authenticated', 'public.videos', 'delete') then
    raise exception 'Video rows and lifecycle fields must be written only by trusted backend services.';
  end if;

  if has_function_privilege('anon', 'public.complete_video_processing_job(uuid,text,text)', 'execute')
     or has_function_privilege('authenticated', 'public.complete_video_processing_job(uuid,text,text)', 'execute')
     or has_function_privilege('anon', 'public.fail_video_processing_job(uuid,text,boolean)', 'execute')
     or has_function_privilege('authenticated', 'public.fail_video_processing_job(uuid,text,boolean)', 'execute') then
    raise exception 'App roles must not complete or fail video processing jobs.';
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
end;
$$;
