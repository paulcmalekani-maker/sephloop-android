create or replace function private.sync_video_bookmark_count()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if tg_op = 'INSERT' then
    update public.videos
    set bookmark_count = bookmark_count + 1
    where id = new.video_id;
    return new;
  end if;

  update public.videos
  set bookmark_count = greatest(0, bookmark_count - 1)
  where id = old.video_id;
  return old;
end;
$$;

revoke all on function private.sync_video_bookmark_count() from public, anon, authenticated;
