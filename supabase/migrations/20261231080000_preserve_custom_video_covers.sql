-- Preserve creator-selected covers when the processing worker publishes a video.
-- The worker verifies the selected B2 object before calling this function. This
-- database-side guard also prevents a future worker change from overwriting it.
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
declare
  v_thumbnail_storage_key text;
begin
  update public.videos
  set status = 'published',
      playback_storage_key = p_playback_storage_key,
      thumbnail_storage_key = case
        when thumbnail_storage_key like '%/custom-cover.jpg'
          then thumbnail_storage_key
        else p_thumbnail_storage_key
      end,
      thumbnail_key = case
        when thumbnail_storage_key like '%/custom-cover.jpg'
          then thumbnail_storage_key
        else p_thumbnail_storage_key
      end,
      processing_error = null,
      processing_completed_at = now()
  where id = p_video_id and status = 'processing'
  returning thumbnail_storage_key into v_thumbnail_storage_key;

  if not found then
    raise exception 'Video % is not in processing state', p_video_id;
  end if;

  if v_thumbnail_storage_key is null then
    raise exception 'Video % has no published thumbnail', p_video_id;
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

revoke all on function public.complete_video_processing_job(uuid, text, text) from public, anon, authenticated;
grant execute on function public.complete_video_processing_job(uuid, text, text) to service_role;
