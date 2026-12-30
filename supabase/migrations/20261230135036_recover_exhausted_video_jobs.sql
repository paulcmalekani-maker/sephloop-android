create or replace function public.claim_video_processing_job()
returns setof public.video_processing_jobs
language plpgsql
security invoker
set search_path = ''
as $$
begin
  update public.video_processing_jobs
  set status = 'failed',
      last_error = coalesce(last_error, 'Processing worker claim expired after the maximum number of attempts.'),
      claimed_at = null,
      updated_at = now()
  where status = 'processing'
    and attempts >= 3
    and claimed_at < now() - interval '15 minutes';

  update public.videos v
  set status = 'failed',
      processing_error = coalesce(j.last_error, 'Video processing exhausted its retry limit.')
  from public.video_processing_jobs j
  where j.video_id = v.id
    and j.status = 'failed'
    and j.attempts >= 3
    and v.status = 'processing';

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

revoke all on function public.claim_video_processing_job() from public, anon, authenticated;
grant execute on function public.claim_video_processing_job() to service_role;
