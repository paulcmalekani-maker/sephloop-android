-- Live room metadata only. Audio/video media is transported directly by LiveKit.
create table if not exists public.live_sessions (
    id uuid primary key default gen_random_uuid(),
    creator_id uuid not null references auth.users(id) on delete cascade,
    room_name text not null unique,
    title text not null check (char_length(title) between 1 and 100),
    category text,
    visibility text not null default 'public' check (visibility in ('public', 'followers', 'private')),
    status text not null default 'live' check (status in ('live', 'ended')),
    viewer_count integer not null default 0 check (viewer_count >= 0),
    max_viewers integer not null default 100 check (max_viewers between 1 and 1000),
    started_at timestamptz not null default now(),
    ended_at timestamptz,
    created_at timestamptz not null default now()
);

create unique index if not exists live_sessions_one_active_per_creator
    on public.live_sessions (creator_id)
    where status = 'live';

create index if not exists live_sessions_discovery_idx
    on public.live_sessions (status, visibility, started_at desc);

alter table public.live_sessions enable row level security;

drop policy if exists "Live sessions are discoverable by permitted viewers" on public.live_sessions;
create policy "Live sessions are discoverable by permitted viewers"
    on public.live_sessions for select to authenticated
    using (
        status = 'live'
        and (
            creator_id = auth.uid()
            or visibility = 'public'
            or (
                visibility = 'followers'
                and exists (
                    select 1 from public.follows f
                    where f.follower_id = auth.uid()
                      and f.following_id = live_sessions.creator_id
                )
            )
        )
    );

-- Session creation, ending, viewer counts and token issuance are server-controlled.
revoke insert, update, delete on public.live_sessions from anon, authenticated;
grant select on public.live_sessions to authenticated;
