create policy "Users can update their own view progress"
on public.video_views
for update
to authenticated
using (user_id = (select auth.uid()))
with check (user_id = (select auth.uid()));

create or replace function public.record_video_watch(
  p_video_id uuid,
  p_watched_seconds numeric,
  p_completed boolean default false
)
returns boolean
language plpgsql
security invoker
set search_path = ''
as $function$
declare
  v_user_id uuid := auth.uid();
  v_session_id text := to_char(now() at time zone 'UTC', 'YYYY-MM-DD');
  v_duration numeric;
  v_delta numeric;
begin
  if v_user_id is null then
    raise exception 'Authentication required';
  end if;

  select duration_seconds into v_duration
  from public.videos
  where id = p_video_id and status = 'published';

  if not found then
    raise exception 'Video not found or not visible';
  end if;

  v_delta := least(greatest(coalesce(p_watched_seconds, 0), 0), greatest(v_duration, 0));

  insert into public.video_views (video_id, user_id, session_id, watched_seconds, completed)
  values (p_video_id, v_user_id, v_session_id, v_delta, coalesce(p_completed, false))
  on conflict (video_id, user_id, session_id)
    where user_id is not null and session_id is not null
  do update set
    watched_seconds = least(v_duration, coalesce(public.video_views.watched_seconds, 0) + excluded.watched_seconds),
    completed = public.video_views.completed or excluded.completed,
    created_at = now();

  return true;
end;
$function$;

revoke all on function public.record_video_watch(uuid,numeric,boolean) from public, anon;
grant execute on function public.record_video_watch(uuid,numeric,boolean) to authenticated;
