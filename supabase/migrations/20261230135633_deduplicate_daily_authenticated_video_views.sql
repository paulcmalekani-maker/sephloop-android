-- Count at most one authenticated view per video per UTC day.
-- The function checks video visibility under the caller's RLS context and
-- derives the user id from auth.uid(), never from client-supplied user data.
create unique index if not exists video_views_daily_user_unique_idx
on public.video_views (video_id, user_id, session_id)
where user_id is not null and session_id is not null;

create or replace function public.record_video_view(p_video_id uuid)
returns boolean
language plpgsql
security invoker
set search_path = ''
as $$
declare
  v_user_id uuid := auth.uid();
  v_session_id text := to_char(now() at time zone 'UTC', 'YYYY-MM-DD');
begin
  if v_user_id is null then
    raise exception 'Authentication required';
  end if;

  perform 1
  from public.videos
  where id = p_video_id
    and status = 'published';

  if not found then
    raise exception 'Video not found or not visible';
  end if;

  insert into public.video_views (video_id, user_id, session_id)
  values (p_video_id, v_user_id, v_session_id)
  on conflict (video_id, user_id, session_id)
    where user_id is not null and session_id is not null
    do nothing;

  return found;
end;
$$;

revoke all on function public.record_video_view(uuid) from public, anon;
grant execute on function public.record_video_view(uuid) to authenticated;
