-- Live social layer integrated with the canonical live_streams model.
-- All writes and reads are mediated by authenticated Edge Functions.
alter table public.live_streams
  add column if not exists visibility text not null default 'public'
    check (visibility in ('public','followers','private')),
  add column if not exists max_guest_slots integer not null default 3
    check (max_guest_slots between 1 and 4),
  add column if not exists slow_mode_seconds integer not null default 2
    check (slow_mode_seconds between 0 and 60),
  add column if not exists reaction_count bigint not null default 0
    check (reaction_count >= 0);

alter table public.live_stream_participants
  drop constraint if exists live_stream_participants_role_check;
alter table public.live_stream_participants
  add constraint live_stream_participants_role_check
  check (role in ('host','viewer','guest'));

create table if not exists public.live_guest_requests (
  id uuid primary key default gen_random_uuid(),
  stream_id uuid not null references public.live_streams(id) on delete cascade,
  guest_id uuid not null references auth.users(id) on delete cascade,
  status text not null default 'pending'
    check (status in ('pending','approved','rejected','removed','left')),
  is_muted boolean not null default false,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique (stream_id, guest_id)
);
create index if not exists live_guest_requests_stream_status_idx
  on public.live_guest_requests(stream_id, status, created_at);

create table if not exists public.live_moderators (
  stream_id uuid not null references public.live_streams(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  granted_by uuid not null references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (stream_id, user_id)
);

create table if not exists public.live_bans (
  stream_id uuid not null references public.live_streams(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  reason text,
  banned_by uuid not null references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (stream_id, user_id)
);

create table if not exists public.live_comments (
  id uuid primary key default gen_random_uuid(),
  stream_id uuid not null references public.live_streams(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  body text not null check (char_length(body) between 1 and 500),
  is_hidden boolean not null default false,
  created_at timestamptz not null default now()
);
create index if not exists live_comments_stream_created_idx
  on public.live_comments(stream_id, created_at desc);

create table if not exists public.live_reactions (
  id bigint generated always as identity primary key,
  stream_id uuid not null references public.live_streams(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  emoji text not null check (emoji in ('❤️','👏','😂','🔥','💜')),
  created_at timestamptz not null default now()
);
create index if not exists live_reactions_stream_created_idx
  on public.live_reactions(stream_id, created_at desc);

create table if not exists public.live_gifts (
  id uuid primary key default gen_random_uuid(),
  stream_id uuid not null references public.live_streams(id) on delete cascade,
  sender_id uuid not null references auth.users(id) on delete cascade,
  gift_code text not null check (gift_code in ('heart','flower','star','fire','crown')),
  created_at timestamptz not null default now()
);
create index if not exists live_gifts_stream_created_idx
  on public.live_gifts(stream_id, created_at desc);

create table if not exists public.live_notifications (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  actor_id uuid not null references auth.users(id) on delete cascade,
  stream_id uuid not null references public.live_streams(id) on delete cascade,
  kind text not null check (kind in ('creator_live','guest_request','guest_approved','moderator_added')),
  read_at timestamptz,
  created_at timestamptz not null default now(),
  unique (user_id, stream_id, kind, actor_id)
);
create index if not exists live_notifications_user_created_idx
  on public.live_notifications(user_id, created_at desc);

create table if not exists public.live_reports (
  id uuid primary key default gen_random_uuid(),
  stream_id uuid not null references public.live_streams(id) on delete cascade,
  reporter_id uuid not null references auth.users(id) on delete cascade,
  reason text not null check (char_length(reason) between 3 and 500),
  created_at timestamptz not null default now()
);
create index if not exists live_reports_stream_created_idx
  on public.live_reports(stream_id, created_at desc);

alter table public.live_guest_requests enable row level security;
alter table public.live_moderators enable row level security;
alter table public.live_bans enable row level security;
alter table public.live_comments enable row level security;
alter table public.live_reactions enable row level security;
alter table public.live_gifts enable row level security;
alter table public.live_notifications enable row level security;
alter table public.live_reports enable row level security;

-- These tables are intentionally inaccessible through the client Data API.
-- Authenticated Edge Functions use service_role only after verifying the caller.
revoke all on public.live_guest_requests, public.live_moderators, public.live_bans,
  public.live_comments, public.live_reactions, public.live_gifts,
  public.live_notifications, public.live_reports from anon, authenticated;
grant all on public.live_guest_requests, public.live_moderators, public.live_bans,
  public.live_comments, public.live_reactions, public.live_gifts,
  public.live_notifications, public.live_reports to service_role;
grant usage, select on sequence public.live_reactions_id_seq to service_role;

-- Keep canonical stream records server-controlled, including new social settings.
revoke all on public.live_streams from anon, authenticated;

-- Serialize guest approvals so concurrent host/moderator requests cannot exceed seat capacity.
create or replace function public.approve_live_guest_request(
  p_stream_id uuid,
  p_request_id uuid,
  p_max_guest_slots integer
) returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_guest_id uuid;
  v_status text;
  v_approved_count integer;
begin
  if not exists (
    select 1 from public.live_streams s
    where s.id = p_stream_id and s.status = 'live'
  ) then
    raise exception 'live_stream_not_active';
  end if;

  perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(p_stream_id::text, 0));

  select r.guest_id, r.status
    into v_guest_id, v_status
    from public.live_guest_requests r
   where r.id = p_request_id and r.stream_id = p_stream_id
   for update;

  if v_guest_id is null then
    raise exception 'guest_request_not_found';
  end if;

  if v_status = 'approved' then
    return v_guest_id;
  end if;

  select count(*)::integer into v_approved_count
    from public.live_guest_requests r
   where r.stream_id = p_stream_id and r.status = 'approved';

  if v_approved_count >= p_max_guest_slots then
    raise exception 'guest_slots_full';
  end if;

  update public.live_guest_requests
     set status = 'approved', updated_at = pg_catalog.now()
   where id = p_request_id and stream_id = p_stream_id;

  return v_guest_id;
end;
$$;

revoke all on function public.approve_live_guest_request(uuid, uuid, integer) from public, anon, authenticated;
grant execute on function public.approve_live_guest_request(uuid, uuid, integer) to service_role;
