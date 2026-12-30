-- Private B2 upload metadata and a retryable FFmpeg processing queue.
alter table public.videos
  add column if not exists file_size_bytes bigint,
  add column if not exists mime_type text,
  add column if not exists upload_expires_at timestamptz,
  add column if not exists upload_completed_at timestamptz,
  add column if not exists playback_storage_key text,
  add column if not exists thumbnail_storage_key text,
  add column if not exists processing_error text,
  add column if not exists processing_completed_at timestamptz;

alter table public.videos
  add constraint videos_file_size_bytes_check
    check (file_size_bytes is null or file_size_bytes between 1 and 524288000),
  add constraint videos_mime_type_check
    check (mime_type is null or mime_type in ('video/mp4', 'video/quicktime', 'video/webm'));

create index if not exists videos_public_feed_idx
  on public.videos (created_at desc, id desc)
  where status = 'published' and visibility = 'public';

create index if not exists videos_trending_feed_idx
  on public.videos (view_count desc, created_at desc, id desc)
  where status = 'published' and visibility = 'public';

create table public.video_processing_jobs (
  id uuid primary key default gen_random_uuid(),
  video_id uuid not null unique references public.videos(id) on delete cascade,
  status text not null default 'pending'
    check (status in ('pending', 'processing', 'completed', 'failed')),
  attempts integer not null default 0 check (attempts between 0 and 3),
  claimed_at timestamptz,
  last_error text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index video_processing_jobs_claim_idx
  on public.video_processing_jobs (status, created_at)
  where attempts < 3;

alter table public.video_processing_jobs enable row level security;
revoke all on public.video_processing_jobs from anon, authenticated;
grant select, insert, update, delete on public.video_processing_jobs to service_role;

create or replace function private.enqueue_video_processing_job()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if new.status = 'processing'
     and new.upload_completed_at is not null
     and (
       tg_op = 'INSERT'
       or old.upload_completed_at is distinct from new.upload_completed_at
       or old.status is distinct from new.status
     )
  then
    insert into public.video_processing_jobs (video_id, status, attempts, claimed_at, last_error)
    values (new.id, 'pending', 0, null, null)
    on conflict (video_id) do update
      set status = 'pending',
          attempts = 0,
          claimed_at = null,
          last_error = null,
          updated_at = now();
  end if;
  return new;
end;
$$;

revoke all on function private.enqueue_video_processing_job() from public, anon, authenticated;

drop trigger if exists videos_enqueue_processing on public.videos;
create trigger videos_enqueue_processing
after insert or update of status, upload_completed_at on public.videos
for each row execute function private.enqueue_video_processing_job();

create or replace function public.claim_video_processing_job()
returns setof public.video_processing_jobs
language plpgsql
security invoker
set search_path = ''
as $$
begin
  return query
  with candidate as (
    select j.id
    from public.video_processing_jobs j
    where j.attempts < 3
      and (
        j.status = 'pending'
        or (
          j.status = 'processing'
          and j.claimed_at < now() - interval '15 minutes'
        )
      )
    order by j.created_at
    for update skip locked
    limit 1
  )
  update public.video_processing_jobs j
  set status = 'processing',
      attempts = j.attempts + 1,
      claimed_at = now(),
      updated_at = now()
  from candidate
  where j.id = candidate.id
  returning j.*;
end;
$$;

create or replace function public.complete_video_processing_job(
  p_video_id uuid,
  p_playback_storage_key text,
  p_thumbnail_storage_key text
)
returns void
language plpgsql
security invoker
set search_path = ''
as $$
begin
  update public.videos
  set status = 'published',
      playback_storage_key = p_playback_storage_key,
      thumbnail_storage_key = p_thumbnail_storage_key,
      thumbnail_key = p_thumbnail_storage_key,
      processing_error = null,
      processing_completed_at = now()
  where id = p_video_id and status = 'processing';

  if not found then
    raise exception 'Video % is not in processing state', p_video_id;
  end if;

  update public.video_processing_jobs
  set status = 'completed',
      last_error = null,
      claimed_at = null,
      updated_at = now()
  where video_id = p_video_id and status = 'processing';

  if not found then
    raise exception 'Processing job for video % is not in processing state', p_video_id;
  end if;
end;
$$;

create or replace function public.fail_video_processing_job(
  p_video_id uuid,
  p_error text,
  p_terminal boolean
)
returns void
language plpgsql
security invoker
set search_path = ''
as $$
begin
  update public.video_processing_jobs
  set status = case when p_terminal then 'failed' else 'pending' end,
      last_error = left(coalesce(p_error, 'Video processing failed'), 4000),
      claimed_at = null,
      updated_at = now()
  where video_id = p_video_id and status = 'processing';

  if not found then
    raise exception 'Processing job for video % is not in processing state', p_video_id;
  end if;

  if p_terminal then
    update public.videos
    set status = 'failed',
        processing_error = left(coalesce(p_error, 'Video processing failed'), 4000)
    where id = p_video_id and status = 'processing';
  end if;
end;
$$;

revoke all on function public.claim_video_processing_job() from public, anon, authenticated;
revoke all on function public.complete_video_processing_job(uuid, text, text) from public, anon, authenticated;
revoke all on function public.fail_video_processing_job(uuid, text, boolean) from public, anon, authenticated;
grant execute on function public.claim_video_processing_job() to service_role;
grant execute on function public.complete_video_processing_job(uuid, text, text) to service_role;
grant execute on function public.fail_video_processing_job(uuid, text, boolean) to service_role;
