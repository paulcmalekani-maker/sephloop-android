alter table public.videos
  add column if not exists bookmark_count bigint not null default 0
  check (bookmark_count >= 0);

alter table public.profiles
  add column if not exists is_verified boolean not null default false;

update public.videos v
set bookmark_count = (
  select count(*)::bigint from public.bookmarks b where b.video_id = v.id
);

create or replace function private.sync_video_bookmark_count()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  target_video_id uuid;
begin
  target_video_id := coalesce(new.video_id, old.video_id);
  update public.videos
  set bookmark_count = (
    select count(*)::bigint
    from public.bookmarks b
    where b.video_id = target_video_id
  )
  where id = target_video_id;
  if tg_op = 'DELETE' then return old; end if;
  return new;
end;
$$;

revoke all on function private.sync_video_bookmark_count() from public, anon, authenticated;
drop trigger if exists bookmarks_sync_video_count on public.bookmarks;
create trigger bookmarks_sync_video_count
after insert or delete on public.bookmarks
for each row execute function private.sync_video_bookmark_count();

create or replace function private.prevent_self_verification_changes()
returns trigger
language plpgsql
set search_path = ''
as $$
declare
  request_role text := current_setting('request.jwt.claim.role', true);
begin
  if new.is_verified is distinct from old.is_verified
     and request_role in ('anon', 'authenticated') then
    raise exception 'Verification status can only be changed by platform administrators.'
      using errcode = '42501';
  end if;
  return new;
end;
$$;

revoke all on function private.prevent_self_verification_changes() from public, anon, authenticated;
drop trigger if exists profiles_protect_verification on public.profiles;
create trigger profiles_protect_verification
before update of is_verified on public.profiles
for each row execute function private.prevent_self_verification_changes();

comment on column public.profiles.is_verified is
  'Platform-managed creator verification. Client users cannot change this field.';
comment on column public.videos.bookmark_count is
  'Maintained automatically from public.bookmarks insert and delete events.';
