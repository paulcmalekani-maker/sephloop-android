create or replace function public.complete_video_processing_job(
  p_job_id uuid,
  p_video_id uuid,
  p_playback_key text,
  p_playback_renditions jsonb,
  p_thumbnail_key text,
  p_branded_size bigint,
  p_duration_seconds numeric
)
returns boolean
language plpgsql
security invoker
set search_path = ''
as $function$
declare
  v_job public.video_processing_jobs%rowtype;
  v_video public.videos%rowtype;
begin
  if p_job_id is null or p_video_id is null or p_playback_key is null
     or p_thumbnail_key is null or p_branded_size is null or p_branded_size <= 0
     or p_duration_seconds is null or p_duration_seconds < 0 or p_duration_seconds > 600
     or jsonb_typeof(p_playback_renditions) <> 'object' then
    raise exception 'invalid_video_processing_completion';
  end if;

  select * into v_job
  from public.video_processing_jobs
  where id = p_job_id and video_id = p_video_id
  for update;

  if not found or v_job.status <> 'processing' or v_job.output_reservation_id is null then
    return false;
  end if;

  select * into v_video
  from public.videos
  where id = p_video_id
  for update;

  if not found or v_video.status <> 'processing' or v_video.upload_completed_at is null then
    return false;
  end if;

  update public.video_download_assets
  set status = 'ready',
      size_bytes = p_branded_size,
      content_type = 'video/mp4',
      completed_at = now(),
      last_error = null,
      next_retry_at = null,
      updated_at = now()
  where video_id = p_video_id and status in ('processing', 'pending');

  if not found then
    raise exception 'video_download_asset_missing';
  end if;

  update public.videos
  set status = 'published',
      playback_storage_key = p_playback_key,
      playback_renditions = p_playback_renditions,
      thumbnail_storage_key = p_thumbnail_key,
      thumbnail_key = p_thumbnail_key,
      duration_seconds = p_duration_seconds,
      processing_error = null,
      processing_completed_at = now()
  where id = p_video_id;

  update public.video_processing_jobs
  set status = 'completed',
      claimed_at = null,
      output_reservation_id = null,
      last_error = null,
      updated_at = now()
  where id = p_job_id;

  return true;
end;
$function$;

create or replace function public.fail_video_processing_job(
  p_job_id uuid,
  p_error text
)
returns jsonb
language plpgsql
security invoker
set search_path = ''
as $function$
declare
  v_job public.video_processing_jobs%rowtype;
  v_terminal boolean;
  v_retry_at timestamptz;
  v_message text;
begin
  if p_job_id is null then raise exception 'invalid_processing_job_id'; end if;
  v_message := left(coalesce(nullif(trim(p_error), ''), 'Video processing failed.'), 1500);

  select * into v_job
  from public.video_processing_jobs
  where id = p_job_id
  for update;

  if not found or v_job.status in ('completed', 'failed') then
    return jsonb_build_object('ignored', true);
  end if;

  v_terminal := v_job.attempts >= 5;
  v_retry_at := now() + make_interval(secs => least(900, 30 * power(2, greatest(v_job.attempts - 1, 0)))::integer);

  update public.video_processing_jobs
  set status = case when v_terminal then 'failed' else 'pending' end,
      claimed_at = null,
      next_attempt_at = case when v_terminal then now() else v_retry_at end,
      last_error = v_message,
      updated_at = now()
  where id = p_job_id;

  update public.videos
  set status = case when v_terminal then 'failed' else 'processing' end,
      processing_error = v_message
  where id = v_job.video_id and status = 'processing';

  update public.video_download_assets
  set status = case when v_terminal then 'failed' else 'pending' end,
      attempt_count = v_job.attempts,
      next_retry_at = case when v_terminal then null else v_retry_at end,
      last_error = v_message,
      updated_at = now()
  where video_id = v_job.video_id;

  return jsonb_build_object(
    'ignored', false,
    'terminal', v_terminal,
    'video_id', v_job.video_id,
    'reservation_id', v_job.output_reservation_id,
    'retry_at', case when v_terminal then null else v_retry_at end
  );
end;
$function$;

revoke all on function public.complete_video_processing_job(uuid, uuid, text, jsonb, text, bigint, numeric)
  from public, anon, authenticated;
revoke all on function public.fail_video_processing_job(uuid, text)
  from public, anon, authenticated;
grant execute on function public.complete_video_processing_job(uuid, uuid, text, jsonb, text, bigint, numeric)
  to service_role;
grant execute on function public.fail_video_processing_job(uuid, text)
  to service_role;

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
      (status = 'pending' and next_attempt_at <= now())
      or (status = 'processing' and claimed_at < now() - interval '20 minutes')
    )
    and (last_dispatched_at is null or last_dispatched_at < now() - interval '30 seconds');
  v_touched := found;
  return v_touched;
end;
$function$;
revoke all on function public.touch_video_processing_dispatch(uuid) from public, anon, authenticated;
grant execute on function public.touch_video_processing_dispatch(uuid) to service_role;
