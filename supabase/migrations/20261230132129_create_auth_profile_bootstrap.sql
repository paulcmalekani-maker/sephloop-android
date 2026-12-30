create schema if not exists private;

create or replace function private.handle_new_sephloop_user()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  candidate_username text;
  candidate_name text;
begin
  candidate_username := 'user_' || replace(left(new.id::text, 12), '-', '');
  candidate_name := nullif(trim(coalesce(new.raw_user_meta_data ->> 'display_name', new.raw_user_meta_data ->> 'full_name', '')), '');

  insert into public.profiles (id, username, display_name)
  values (new.id, candidate_username, candidate_name)
  on conflict (id) do nothing;

  return new;
end;
$$;

revoke all on function private.handle_new_sephloop_user() from public, anon, authenticated;

drop trigger if exists on_auth_user_created_sephloop on auth.users;
create trigger on_auth_user_created_sephloop
after insert on auth.users
for each row execute function private.handle_new_sephloop_user();

create index if not exists videos_feed_created_at_idx
  on public.videos (created_at desc)
  where status = 'published' and visibility = 'public';

create index if not exists videos_user_created_at_idx
  on public.videos (user_id, created_at desc);

create index if not exists comments_video_created_at_idx
  on public.comments (video_id, created_at desc)
  where is_deleted = false;

create index if not exists follows_following_follower_idx
  on public.follows (following_id, follower_id);
