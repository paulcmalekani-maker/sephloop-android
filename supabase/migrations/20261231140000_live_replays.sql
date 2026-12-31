-- Replay recording uses the existing B2 allocator and object inventory.
alter table public.storage_objects
  drop constraint if exists storage_objects_object_kind_check;
alter table public.storage_objects
  add constraint storage_objects_object_kind_check
  check (object_kind in (
    'video_source','video_playback','video_thumbnail','video_cover',
    'sound_audio','story_media','message_media','live_replay','other'
  ));

create table if not exists public.live_replays (
  id uuid primary key default gen_random_uuid(),
  stream_id uuid not null unique references public.live_streams(id) on delete cascade,
  host_id uuid not null references auth.users(id) on delete cascade,
  storage_account_id uuid not null references public.storage_accounts(id),
  reservation_id uuid references public.storage_reservations(id),
  object_key text not null unique,
  egress_id text unique,
  status text not null default 'reserved'
    check (status in ('reserved','recording','processing','ready','failed','deleted')),
  size_bytes bigint check (size_bytes is null or size_bytes >= 0),
  duration_ms bigint check (duration_ms is null or duration_ms >= 0),
  failure_code text,
  started_at timestamptz,
  ready_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists live_replays_host_created_idx
  on public.live_replays(host_id, created_at desc);
create index if not exists live_replays_status_idx
  on public.live_replays(status, updated_at);

alter table public.live_replays enable row level security;
revoke all on public.live_replays from anon, authenticated;
grant select, insert, update, delete on public.live_replays to service_role;
