alter table public.video_views
  add column if not exists visit_id uuid;

create unique index if not exists video_views_visit_id_unique_idx
  on public.video_views (visit_id)
  where visit_id is not null;

create or replace function public.record_video_view(
  p_video_id uuid,
  p_visit_id uuid
)
returns boolean
language plpgsql
security definer
set search_path = ''
as $function$
declare
  v_user_id uuid := auth.uid();
begin
  if p_visit_id is null then
    raise exception 'A visit identifier is required';
  end if;

  perform 1
  from public.videos
  where id = p_video_id
    and status = 'published';

  if not found then
    raise exception 'Video not found or not visible';
  end if;

  insert into public.video_views (
    video_id,
    user_id,
    session_id,
    visit_id
  )
  values (
    p_video_id,
    v_user_id,
    null,
    p_visit_id
  )
  on conflict (visit_id)
    where visit_id is not null
  do nothing;

  return found;
end;
$function$;

revoke all on function public.record_video_view(uuid, uuid) from public;
grant execute on function public.record_video_view(uuid, uuid) to anon, authenticated;
revoke all on function public.record_video_view(uuid) from public, anon, authenticated;
