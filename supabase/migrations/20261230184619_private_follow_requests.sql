-- Private accounts require creator approval before a follow relationship exists.
create table if not exists public.follow_requests (
  follower_id uuid not null references public.profiles(id) on delete cascade,
  following_id uuid not null references public.profiles(id) on delete cascade,
  status text not null default 'pending'
    check (status in ('pending', 'accepted', 'rejected')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  responded_at timestamptz,
  primary key (follower_id, following_id),
  constraint follow_requests_not_self check (follower_id <> following_id)
);

create index if not exists follow_requests_incoming_pending_idx
  on public.follow_requests(following_id, created_at desc)
  where status = 'pending';
create index if not exists follow_requests_outgoing_idx
  on public.follow_requests(follower_id, created_at desc);

alter table public.follow_requests enable row level security;
revoke all on public.follow_requests from anon, authenticated;
grant select, insert, update, delete on public.follow_requests to authenticated;

drop policy if exists "Follow requests visible to participants" on public.follow_requests;
create policy "Follow requests visible to participants"
on public.follow_requests for select to authenticated
using (
  follower_id = (select auth.uid())
  or following_id = (select auth.uid())
);

drop policy if exists "Users request to follow private accounts" on public.follow_requests;
create policy "Users request to follow private accounts"
on public.follow_requests for insert to authenticated
with check (
  follower_id = (select auth.uid())
  and status = 'pending'
  and exists (
    select 1 from public.profiles p
    where p.id = following_id and p.is_private = true
  )
  and not exists (
    select 1 from public.follows f
    where f.follower_id = (select auth.uid())
      and f.following_id = follow_requests.following_id
  )
);

drop policy if exists "Creators decide pending follow requests" on public.follow_requests;
create policy "Creators decide pending follow requests"
on public.follow_requests for update to authenticated
using (
  following_id = (select auth.uid())
  and status = 'pending'
)
with check (
  following_id = (select auth.uid())
  and status in ('accepted', 'rejected')
);

drop policy if exists "Requesters cancel their follow requests" on public.follow_requests;
create policy "Requesters cancel their follow requests"
on public.follow_requests for delete to authenticated
using (
  follower_id = (select auth.uid())
  and status in ('pending', 'rejected')
);

create or replace function private.validate_follow_request_update()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  if old.status <> 'pending'
     or new.follower_id <> old.follower_id
     or new.following_id <> old.following_id
     or new.created_at <> old.created_at
     or new.status not in ('accepted', 'rejected') then
    raise exception 'Only the account owner can decide a pending follow request.';
  end if;

  new.responded_at := now();
  new.updated_at := now();
  return new;
end;
$$;

revoke all on function private.validate_follow_request_update() from public, anon, authenticated;
drop trigger if exists follow_requests_validate_update on public.follow_requests;
create trigger follow_requests_validate_update
before update on public.follow_requests
for each row execute function private.validate_follow_request_update();

create or replace function private.apply_accepted_follow_request()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if old.status = 'pending' and new.status = 'accepted' then
    insert into public.follows(follower_id, following_id)
    values (new.follower_id, new.following_id)
    on conflict (follower_id, following_id) do nothing;
  end if;
  return new;
end;
$$;

revoke all on function private.apply_accepted_follow_request() from public, anon, authenticated;
drop trigger if exists follow_requests_accept on public.follow_requests;
create trigger follow_requests_accept
after update of status on public.follow_requests
for each row execute function private.apply_accepted_follow_request();

-- Direct follows remain available for public accounts only. Accepted private
-- requests are inserted by the protected database trigger above.
drop policy if exists "Users follow from their own account" on public.follows;
create policy "Users follow public accounts from their own account"
on public.follows for insert to authenticated
with check (
  follower_id = (select auth.uid())
  and exists (
    select 1 from public.profiles p
    where p.id = following_id and p.is_private = false
  )
);

comment on table public.follow_requests is
'Private-account follow requests. Only the requester and requested creator can read each request; only the creator can accept or reject it.';
