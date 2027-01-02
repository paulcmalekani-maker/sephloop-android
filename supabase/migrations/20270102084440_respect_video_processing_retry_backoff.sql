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
