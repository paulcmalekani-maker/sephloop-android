-- SephLoop Live social layer. Media remains on the self-hosted LiveKit SFU.
alter table public.live_sessions
  add column if not exists max_guest_slots integer not null default 3
    check (max_guest_slots between 1 and 4),
  add column if not exists recording_egress_id text,
  add column if not exists recording_enabled boolean not null default false,
  add column if not exists slow_mode_seconds integer not null default 2
    check (slow_mode_seconds between 0 and 60),
  add column if not exists reaction_count bigint not null default 0
    check (reaction_count >= 0);

create table if not exists public.live_guest_requests (
  id uuid primary key default gen_random_uuid(),
  live_session_id uuid not null references public.live_sessions(id) on delete cascade,
  guest_id uuid not null references public.profiles(id) on delete cascade,
  status text not null default 'pending'
    check (status in ('pending','approved','rejected','removed')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique (live_session_id, guest_id)
);
create index if not exists live_guest_requests_session_status_idx
  on public.live_guest_requests(live_session_id, status, created_at);

create table if not exists public.live_moderators (
  live_session_id uuid not null references public.live_sessions(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  granted_by uuid not null references public.profiles(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (live_session_id, user_id)
);

create table if not exists public.live_bans (
  live_session_id uuid not null references public.live_sessions(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  reason text,
  banned_by uuid not null references public.profiles(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (live_session_id, user_id)
);

create table if not exists public.live_comments (
  id uuid primary key default gen_random_uuid(),
  live_session_id uuid not null references public.live_sessions(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  body text not null check (char_length(body) between 1 and 500),
  is_hidden boolean not null default false,
  created_at timestamptz not null default now()
);
create index if not exists live_comments_session_created_idx
  on public.live_comments(live_session_id, created_at desc);

create table if not exists public.live_reactions (
  id bigint generated always as identity primary key,
  live_session_id uuid not null references public.live_sessions(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  emoji text not null check (emoji in ('❤️','👏','😂','🔥','💜')),
  created_at timestamptz not null default now()
);
create index if not exists live_reactions_session_created_idx
  on public.live_reactions(live_session_id, created_at desc);

create table if not exists public.live_notifications (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references public.profiles(id) on delete cascade,
  actor_id uuid not null references public.profiles(id) on delete cascade,
  live_session_id uuid not null references public.live_sessions(id) on delete cascade,
  kind text not null check (kind in ('creator_live','guest_request','guest_approved')),
  read_at timestamptz,
  created_at timestamptz not null default now(),
  unique (user_id, live_session_id, kind)
);
create index if not exists live_notifications_user_created_idx
  on public.live_notifications(user_id, created_at desc);

create table if not exists public.live_reports (
  id uuid primary key default gen_random_uuid(),
  live_session_id uuid not null references public.live_sessions(id) on delete cascade,
  reporter_id uuid not null references public.profiles(id) on delete cascade,
  reason text not null check (char_length(reason) between 3 and 500),
  created_at timestamptz not null default now()
);

create table if not exists public.live_replays (
  id uuid primary key default gen_random_uuid(),
  live_session_id uuid not null references public.live_sessions(id) on delete cascade,
  creator_id uuid not null references public.profiles(id) on delete cascade,
  egress_id text not null unique,
  storage_key text not null unique,
  status text not null default 'recording'
    check (status in ('recording','processing','ready','failed')),
  duration_seconds integer,
  created_at timestamptz not null default now(),
  completed_at timestamptz
);
create index if not exists live_replays_creator_created_idx
  on public.live_replays(creator_id, created_at desc);

alter table public.live_guest_requests enable row level security;
alter table public.live_moderators enable row level security;
alter table public.live_bans enable row level security;
alter table public.live_comments enable row level security;
alter table public.live_reactions enable row level security;
alter table public.live_notifications enable row level security;
alter table public.live_reports enable row level security;
alter table public.live_replays enable row level security;

drop policy if exists "Live comments visible to session audience" on public.live_comments;
create policy "Live comments visible to session audience" on public.live_comments
for select to authenticated using (
  exists (
    select 1 from public.live_sessions s
    where s.id = live_session_id and s.status = 'live'
      and (
        s.creator_id = (select auth.uid())
        or s.visibility = 'public'
        or (s.visibility = 'followers' and exists (
          select 1 from public.follows f
          where f.follower_id = (select auth.uid()) and f.following_id = s.creator_id
        ))
      )
  )
);

drop policy if exists "Live reactions visible to session audience" on public.live_reactions;
create policy "Live reactions visible to session audience" on public.live_reactions
for select to authenticated using (
  exists (
    select 1 from public.live_sessions s
    where s.id = live_session_id and s.status = 'live'
      and (s.creator_id = (select auth.uid()) or s.visibility = 'public'
        or (s.visibility = 'followers' and exists (
          select 1 from public.follows f
          where f.follower_id = (select auth.uid()) and f.following_id = s.creator_id
        )))
  )
);

drop policy if exists "Guest requests visible to guest and host" on public.live_guest_requests;
create policy "Guest requests visible to guest and host" on public.live_guest_requests
for select to authenticated using (
  guest_id = (select auth.uid()) or exists (
    select 1 from public.live_sessions s
    where s.id = live_session_id and s.creator_id = (select auth.uid())
  ) or exists (
    select 1 from public.live_moderators m
    where m.live_session_id = live_session_id and m.user_id = (select auth.uid())
  )
);

drop policy if exists "Moderators visible to session owner and members" on public.live_moderators;
create policy "Moderators visible to session owner and members" on public.live_moderators
for select to authenticated using (
  user_id = (select auth.uid()) or exists (
    select 1 from public.live_sessions s
    where s.id = live_session_id and s.creator_id = (select auth.uid())
  )
);

drop policy if exists "Users can read own Live notifications" on public.live_notifications;
create policy "Users can read own Live notifications" on public.live_notifications
for select to authenticated using (user_id = (select auth.uid()));

drop policy if exists "Creators can read own Live replays" on public.live_replays;
create policy "Creators can read own Live replays" on public.live_replays
for select to authenticated using (creator_id = (select auth.uid()));

-- All mutations are performed by the authenticated Edge Function using service-role
-- credentials after checking session ownership, guest approval and moderation rights.
revoke all on public.live_guest_requests, public.live_moderators, public.live_bans,
  public.live_comments, public.live_reactions, public.live_notifications,
  public.live_reports, public.live_replays from anon, authenticated;
grant select on public.live_guest_requests, public.live_moderators, public.live_comments,
  public.live_reactions, public.live_notifications, public.live_replays to authenticated;
grant usage, select on sequence public.live_reactions_id_seq to authenticated;

-- Stream inserts/updates only to clients already allowed by the table RLS policies.
do $$
begin
  alter publication supabase_realtime add table public.live_comments;
exception when duplicate_object then null;
end $$;
do $$
begin
  alter publication supabase_realtime add table public.live_guest_requests;
exception when duplicate_object then null;
end $$;
do $$
begin
  alter publication supabase_realtime add table public.live_reactions;
exception when duplicate_object then null;
end $$;

create table if not exists public.live_gifts (
  id uuid primary key default gen_random_uuid(),
  live_session_id uuid not null references public.live_sessions(id) on delete cascade,
  sender_id uuid not null references public.profiles(id) on delete cascade,
  gift_code text not null check (gift_code in ('heart','flower','star','fire','crown')),
  created_at timestamptz not null default now()
);
create index if not exists live_gifts_session_created_idx
  on public.live_gifts(live_session_id, created_at desc);
alter table public.live_gifts enable row level security;

drop policy if exists "Live gifts visible to session audience" on public.live_gifts;
create policy "Live gifts visible to session audience" on public.live_gifts
for select to authenticated using (
  exists (
    select 1 from public.live_sessions s
    where s.id = live_session_id and s.status = 'live'
      and (s.creator_id = (select auth.uid()) or s.visibility = 'public'
        or (s.visibility = 'followers' and exists (
          select 1 from public.follows f
          where f.follower_id = (select auth.uid()) and f.following_id = s.creator_id
        )))
  )
);
revoke all on public.live_gifts from anon, authenticated;
grant select on public.live_gifts to authenticated;
do $$
begin
  alter publication supabase_realtime add table public.live_gifts;
exception when duplicate_object then null;
end $$;

alter table public.live_guest_requests
  add column if not exists is_muted boolean not null default false;

-- Moderators can join and read the assigned private/followers-only Live room.
alter table public.live_notifications drop constraint if exists live_notifications_kind_check;
alter table public.live_notifications add constraint live_notifications_kind_check
  check (kind in ('creator_live','guest_request','guest_approved','moderator_added'));

drop policy if exists "Live moderators can view assigned sessions" on public.live_sessions;
create policy "Live moderators can view assigned sessions" on public.live_sessions
for select to authenticated using (
  exists (
    select 1 from public.live_moderators m
    where m.live_session_id = live_sessions.id and m.user_id = (select auth.uid())
  )
);

drop policy if exists "Live moderators can read comments" on public.live_comments;
create policy "Live moderators can read comments" on public.live_comments
for select to authenticated using (
  exists (
    select 1 from public.live_moderators m
    where m.live_session_id = live_comments.live_session_id and m.user_id = (select auth.uid())
  )
);

drop policy if exists "Live moderators can read reactions" on public.live_reactions;
create policy "Live moderators can read reactions" on public.live_reactions
for select to authenticated using (
  exists (
    select 1 from public.live_moderators m
    where m.live_session_id = live_reactions.live_session_id and m.user_id = (select auth.uid())
  )
);

drop policy if exists "Live moderators can read gifts" on public.live_gifts;
create policy "Live moderators can read gifts" on public.live_gifts
for select to authenticated using (
  exists (
    select 1 from public.live_moderators m
    where m.live_session_id = live_gifts.live_session_id and m.user_id = (select auth.uid())
  )
);

alter table public.live_comments
  add column if not exists sender_name text not null default 'Viewer',
  add column if not exists sender_username text not null default '';
alter table public.live_gifts
  add column if not exists sender_name text not null default 'Viewer',
  add column if not exists sender_username text not null default '';
