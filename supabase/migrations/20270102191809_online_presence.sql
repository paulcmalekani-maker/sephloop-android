create table if not exists public.user_presence (
  user_id uuid primary key references public.profiles(id) on delete cascade,
  is_online boolean not null default false,
  last_seen_at timestamptz not null default now()
);

create index if not exists user_presence_online_idx
  on public.user_presence(last_seen_at desc)
  where is_online = true;

alter table public.user_presence enable row level security;
revoke all on public.user_presence from anon, authenticated;
grant select, insert, update on public.user_presence to authenticated;

drop policy if exists "Users read permitted presence" on public.user_presence;
create policy "Users read permitted presence"
on public.user_presence for select to authenticated
using (
  user_id = (select auth.uid())
  or exists (
    select 1 from public.follows f
    where f.follower_id = (select auth.uid())
      and f.following_id = user_presence.user_id
  )
  or exists (
    select 1 from public.dm_conversations c
    where (c.participant_low = (select auth.uid()) and c.participant_high = user_presence.user_id)
       or (c.participant_high = (select auth.uid()) and c.participant_low = user_presence.user_id)
  )
);

drop policy if exists "Users publish their own presence" on public.user_presence;
create policy "Users publish their own presence"
on public.user_presence for insert to authenticated
with check (user_id = (select auth.uid()));

drop policy if exists "Users update their own presence" on public.user_presence;
create policy "Users update their own presence"
on public.user_presence for update to authenticated
using (user_id = (select auth.uid()))
with check (user_id = (select auth.uid()));
