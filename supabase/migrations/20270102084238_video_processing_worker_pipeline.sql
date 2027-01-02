-- Reintroduce a reliable, server-side video processing pipeline.
-- Original media remains immutable; every rendered file is a separate B2 object.

alter table public.videos
  add column if not exists playback_renditions jsonb not null default '{}'::jsonb;

alter table public.storage_objects
  drop constraint if exists storage_objects_object_kind_check;

alter table public.storage_objects
  add constraint storage_objects_object_kind_check
  check (object_kind in (
    'video_source', 'post_media', 'video_playback', 'video_download_watermarked',
    'video_thumbnail', 'video_cover', 'sound_audio', 'story_media', 'message_media', 'other'
  ));

create table if not exists public.video_processing_jobs (
  id uuid primary key default gen_random_uuid(),
  video_id uuid not null unique references public.videos(id) on delete cascade,
  status text not null default 'pending'
    check (status in ('pending', 'processing', 'completed', 'failed')),
  attempts integer not null default 0 check (attempts between 0 and 5),
  claimed_at timestamptz,
  next_attempt_at timestamptz not null default now(),
  last_dispatched_at timestamptz,
  output_reservation_id uuid references public.storage_reservations(id) on delete set null,
  last_error text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists video_processing_jobs_claim_idx
  on public.video_processing_jobs (status, next_attempt_at, created_at)
  where attempts < 5;

alter table public.video_processing_jobs enable row level security;
revoke all on public.video_processing_jobs from anon, authenticated;
grant select, insert, update, delete on public.video_processing_jobs to service_role;
drop policy if exists "Service role manages processing jobs" on public.video_processing_jobs;
create policy "Service role manages processing jobs"
  on public.video_processing_jobs for all to service_role
  using (true) with check (true);

create table if not exists public.video_download_assets (
  video_id uuid primary key references public.videos(id) on delete cascade,
  storage_account_id uuid not null references public.storage_accounts(id),
  object_key text not null,
  status text not null default 'pending'
    check (status in ('pending', 'processing', 'ready', 'failed', 'pending_delete')),
  size_bytes bigint check (size_bytes is null or size_bytes >= 0),
  content_type text not null default 'video/mp4' check (content_type = 'video/mp4'),
  creator_username text not null check (char_length(creator_username) between 1 and 30),
  watermark_version text not null default 'moving-v1',
  attempt_count integer not null default 0 check (attempt_count >= 0),
  next_retry_at timestamptz,
  last_error text,
  completed_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique (storage_account_id, object_key)
);

create index if not exists video_download_assets_status_idx
  on public.video_download_assets (status, updated_at);
create index if not exists video_download_assets_storage_account_idx
  on public.video_download_assets (storage_account_id, status);

alter table public.video_download_assets enable row level security;
revoke all on public.video_download_assets from anon, authenticated;
grant select, insert, update, delete on public.video_download_assets to service_role;
drop policy if exists "Service role manages video download assets" on public.video_download_assets;
create policy "Service role manages video download assets"
  on public.video_download_assets for all to service_role
  using (true) with check (true);

create or replace function public.reserve_b2_storage_for_account(
  p_storage_account_id uuid,
  p_requested_bytes bigint,
  p_video_id uuid,
  p_expires_at timestamptz
)
returns uuid
language plpgsql
security invoker
set search_path = ''
as $function$
declare
  v_account public.storage_accounts%rowtype;
  v_active_count integer;
  v_unconfigured_count integer;
  v_reservation_id uuid;
begin
  if p_storage_account_id is null or p_requested_bytes is null or p_requested_bytes <= 0
     or p_expires_at is null or p_expires_at <= now() then
    raise exception 'invalid_storage_reservation_request';
  end if;

  perform pg_advisory_xact_lock(771234567890123::bigint);

  select count(*)::integer,
         count(*) filter (where allocation_limit_bytes is null or usage_reconciled_at is null)::integer
  into v_active_count, v_unconfigured_count
  from public.storage_accounts
  where enabled = true and allocation_enabled = true
    and provider_authorized = true and health_status = 'healthy'
    and reconciliation_in_progress = false;

  if v_active_count = 0 then raise exception 'no_healthy_storage_accounts'; end if;
  if v_active_count > 1 and v_unconfigured_count > 0 then
    raise exception 'storage_capacity_configuration_required';
  end if;

  select * into v_account
  from public.storage_accounts
  where id = p_storage_account_id
    and enabled = true and allocation_enabled = true
    and provider_authorized = true and health_status = 'healthy'
    and reconciliation_in_progress = false
    and (
      (v_active_count = 1 and allocation_limit_bytes is null)
      or (
        allocation_limit_bytes is not null and usage_reconciled_at is not null
        and used_bytes + reserved_bytes + p_requested_bytes <= allocation_limit_bytes
      )
    )
  for update;

  if not found then raise exception 'no_storage_capacity_available'; end if;

  insert into public.storage_reservations (storage_account_id, video_id, requested_bytes, expires_at)
  values (v_account.id, p_video_id, p_requested_bytes, p_expires_at)
  returning id into v_reservation_id;

  update public.storage_accounts
  set reserved_bytes = reserved_bytes + p_requested_bytes, updated_at = now()
  where id = v_account.id;

  return v_reservation_id;
end;
$function$;

revoke all on function public.reserve_b2_storage_for_account(uuid, bigint, uuid, timestamptz)
  from public, anon, authenticated;
grant execute on function public.reserve_b2_storage_for_account(uuid, bigint, uuid, timestamptz)
  to service_role;

create or replace function public.claim_video_processing_job()
returns setof public.video_processing_jobs
language plpgsql
security invoker
set search_path = ''
as $function$
begin
  with expired as (
    update public.video_processing_jobs j
    set status = 'failed',
        last_error = 'The processing worker stopped before completing the job.',
        claimed_at = null,
        updated_at = now()
    where j.status = 'processing'
      and j.attempts >= 5
      and j.claimed_at < now() - interval '20 minutes'
    returning j.video_id, j.last_error
  )
  update public.videos v
  set status = 'failed', processing_error = expired.last_error
  from expired
  where v.id = expired.video_id and v.status = 'processing';

  return query
  with candidate as (
    select j.id
    from public.video_processing_jobs j
    where j.attempts < 5
      and j.next_attempt_at <= now()
      and (
        j.status = 'pending'
        or (j.status = 'processing' and j.claimed_at < now() - interval '20 minutes')
      )
    order by j.created_at
    for update skip locked
    limit 1
  )
  update public.video_processing_jobs j
  set status = 'processing', attempts = j.attempts + 1,
      claimed_at = now(), last_error = null, updated_at = now()
  from candidate
  where j.id = candidate.id
  returning j.*;
end;
$function$;

create or replace function public.touch_video_processing_dispatch(p_video_id uuid)
returns boolean
language plpgsql
security invoker
set search_path = ''
as $function$
declare
  v_touched boolean := false;
begin
  update public.video_processing_jobs
  set last_dispatched_at = now(), updated_at = now()
  where video_id = p_video_id
    and (
      status = 'pending'
      or (status = 'processing' and claimed_at < now() - interval '20 minutes')
    )
    and (last_dispatched_at is null or last_dispatched_at < now() - interval '30 seconds');
  v_touched := found;
  return v_touched;
end;
$function$;

revoke all on function public.claim_video_processing_job() from public, anon, authenticated;
revoke all on function public.touch_video_processing_dispatch(uuid) from public, anon, authenticated;
grant execute on function public.claim_video_processing_job() to service_role;
grant execute on function public.touch_video_processing_dispatch(uuid) to service_role;

create schema if not exists private;

create or replace function private.enqueue_video_processing_job()
returns trigger
language plpgsql
security definer
set search_path = ''
as $function$
begin
  if new.media_type = 'video'
     and new.status = 'processing'
     and new.upload_completed_at is not null
     and (
       tg_op = 'INSERT'
       or old.upload_completed_at is distinct from new.upload_completed_at
       or old.status is distinct from new.status
     )
  then
    insert into public.video_processing_jobs (video_id)
    values (new.id)
    on conflict (video_id) do nothing;
  end if;
  return new;
end;
$function$;

revoke all on function private.enqueue_video_processing_job() from public, anon, authenticated;
drop trigger if exists videos_enqueue_processing on public.videos;
create trigger videos_enqueue_processing
  after insert or update of status, upload_completed_at, media_type on public.videos
  for each row execute function private.enqueue_video_processing_job();
