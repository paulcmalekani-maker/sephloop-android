alter table public.live_streams add column if not exists last_heartbeat_at timestamptz not null default now();
