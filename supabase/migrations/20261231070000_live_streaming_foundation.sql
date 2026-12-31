create table if not exists public.live_streams (
  id uuid primary key default gen_random_uuid(),
  host_id uuid not null references auth.users(id) on delete cascade,
  room_name text not null unique,
  title text not null check (char_length(title) between 1 and 100),
  description text not null default '' check (char_length(description) <= 500),
  status text not null default 'live' check (status in ('live','ended')),
  participant_count integer not null default 0 check (participant_count >= 0),
  created_at timestamptz not null default now(),
  ended_at timestamptz
);
create index if not exists live_streams_status_created_idx on public.live_streams(status, created_at desc);
create index if not exists live_streams_host_created_idx on public.live_streams(host_id, created_at desc);
create table if not exists public.live_stream_participants (
  stream_id uuid not null references public.live_streams(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  role text not null check (role in ('host','viewer')),
  joined_at timestamptz not null default now(),
  last_seen_at timestamptz not null default now(),
  left_at timestamptz,
  primary key(stream_id,user_id)
);
create index if not exists live_stream_participants_user_idx on public.live_stream_participants(user_id, last_seen_at desc);
alter table public.live_streams enable row level security;
alter table public.live_stream_participants enable row level security;
revoke all on public.live_streams from anon, authenticated;
revoke all on public.live_stream_participants from anon, authenticated;
grant all on public.live_streams to service_role;
grant all on public.live_stream_participants to service_role;
