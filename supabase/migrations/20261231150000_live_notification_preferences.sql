alter table public.live_notifications
  drop constraint if exists live_notifications_kind_check;
alter table public.live_notifications
  add constraint live_notifications_kind_check
  check (kind in (
    'creator_live','guest_request','guest_approved','guest_rejected','guest_removed','moderator_added',
    'replay_ready','live_reminder','live_mention','stream_scheduled'
  ));

create table if not exists public.live_notification_preferences (
  user_id uuid primary key references auth.users(id) on delete cascade,
  push_enabled boolean not null default true,
  creator_live boolean not null default true,
  guest_request boolean not null default true,
  guest_approved boolean not null default true,
  moderator_added boolean not null default true,
  replay_ready boolean not null default true,
  live_reminder boolean not null default true,
  live_mention boolean not null default true,
  stream_scheduled boolean not null default true,
  updated_at timestamptz not null default now()
);
alter table public.live_notification_preferences enable row level security;
revoke all on public.live_notification_preferences from anon, authenticated;
grant select, insert, update, delete on public.live_notification_preferences to service_role;
