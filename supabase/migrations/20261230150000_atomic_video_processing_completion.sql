create or replace function public.complete_video_processing_job(
  p_video_id uuid,
  p_playback_storage_key text,
  p_thumbnail_storage_key text
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
  update public.videos
  set
    status = 'published',
    playback_storage_key = p_playback_storage_key,
    thumbnail_storage_key = p_thumbnail_storage_key,
    processing_error = null,
    processing_completed_at = now()
  where id = p_video_id
    and status = 'processing';

  if not found then
    raise exception 'Video % is not in processing state', p_video_id;
  end if;

  update public.video_processing_jobs
  set
    status = 'completed',
    last_error = null,
    claimed_at = null,
    updated_at = now()
  where video_id = p_video_id
    and status = 'processing';

  if not found then
    raise exception 'Processing job for video % is not in processing state', p_video_id;
  end if;
end;
$$;

revoke all on function public.complete_video_processing_job(uuid, text, text)
  from public, anon, authenticated;
grant execute on function public.complete_video_processing_job(uuid, text, text)
  to service_role;

create or replace function public.fail_video_processing_job(
  p_video_id uuid,
  p_error text,
  p_terminal boolean
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
  update public.video_processing_jobs
  set
    status = case when p_terminal then 'failed' else 'pending' end,
    last_error = left(coalesce(p_error, 'Video processing failed'), 4000),
    claimed_at = null,
    updated_at = now()
  where video_id = p_video_id
    and status = 'processing';

  if not found then
    raise exception 'Processing job for video % is not in processing state', p_video_id;
  end if;

  if p_terminal then
    update public.videos
    set
      status = 'failed',
      processing_error = left(coalesce(p_error, 'Video processing failed'), 4000)
    where id = p_video_id
      and status = 'processing';
  end if;
end;
$$;

revoke all on function public.fail_video_processing_job(uuid, text, boolean)
  from public, anon, authenticated;
grant execute on function public.fail_video_processing_job(uuid, text, boolean)
  to service_role;
