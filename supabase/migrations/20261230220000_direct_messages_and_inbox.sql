create table public.dm_conversations (
  id uuid primary key default gen_random_uuid(),
  participant_low uuid not null references public.profiles(id) on delete cascade,
  participant_high uuid not null references public.profiles(id) on delete cascade,
  requested_by uuid not null references public.profiles(id) on delete cascade,
  status text not null default 'pending' check (status in ('pending','accepted','rejected')),
  last_message_at timestamptz,
  last_message_preview text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  check (participant_low < participant_high),
  check (requested_by in (participant_low, participant_high))
);
create unique index dm_conversations_pair_uidx on public.dm_conversations(participant_low,participant_high);
create index dm_conversations_low_recent_idx on public.dm_conversations(participant_low,last_message_at desc nulls last);
create index dm_conversations_high_recent_idx on public.dm_conversations(participant_high,last_message_at desc nulls last);

create table public.dm_messages (
  id uuid primary key default gen_random_uuid(),
  conversation_id uuid not null references public.dm_conversations(id) on delete cascade,
  sender_id uuid not null references public.profiles(id) on delete cascade,
  body text not null check (char_length(body) between 1 and 4000),
  created_at timestamptz not null default now(),
  read_at timestamptz
);
create index dm_messages_conversation_created_idx on public.dm_messages(conversation_id,created_at,id);

create table public.dm_conversation_settings (
  conversation_id uuid not null references public.dm_conversations(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  is_pinned boolean not null default false,
  is_muted boolean not null default false,
  is_hidden boolean not null default false,
  last_read_at timestamptz,
  updated_at timestamptz not null default now(),
  primary key(conversation_id,user_id)
);

create table public.dm_reports (
  id uuid primary key default gen_random_uuid(),
  conversation_id uuid not null references public.dm_conversations(id) on delete cascade,
  reporter_id uuid not null references public.profiles(id) on delete cascade,
  reported_user_id uuid not null references public.profiles(id) on delete cascade,
  reason text not null check (char_length(reason) between 3 and 500),
  created_at timestamptz not null default now(),
  unique(conversation_id,reporter_id)
);

alter table public.dm_conversations enable row level security;
alter table public.dm_messages enable row level security;
alter table public.dm_conversation_settings enable row level security;
alter table public.dm_reports enable row level security;

revoke all on public.dm_conversations, public.dm_messages, public.dm_conversation_settings, public.dm_reports from public, anon, authenticated;
grant select,insert,update on public.dm_conversations to authenticated;
grant select,insert,delete on public.dm_messages to authenticated;
grant update(read_at) on public.dm_messages to authenticated;
grant select,insert,update on public.dm_conversation_settings to authenticated;
grant insert,select on public.dm_reports to authenticated;

create policy "Users create their own direct conversations" on public.dm_conversations
for insert to authenticated with check (requested_by=(select auth.uid()) and (select auth.uid()) in (participant_low,participant_high));
create policy "Requester can retry a rejected request" on public.dm_conversations
for update to authenticated using (requested_by=(select auth.uid()) and status='rejected')
with check (requested_by=(select auth.uid()) and status in ('pending','accepted') and (select auth.uid()) in (participant_low,participant_high));

create policy "Conversation participants can view conversations" on public.dm_conversations
for select to authenticated using ((select auth.uid()) in (participant_low,participant_high));
create policy "Request recipient can decide" on public.dm_conversations
for update to authenticated
using ((select auth.uid()) in (participant_low,participant_high) and requested_by <> (select auth.uid()) and status='pending')
with check ((select auth.uid()) in (participant_low,participant_high) and status in ('accepted','rejected'));

create policy "Participants can read messages" on public.dm_messages
for select to authenticated using (
  exists(select 1 from public.dm_conversations c where c.id=conversation_id
    and (select auth.uid()) in (c.participant_low,c.participant_high))
);
create policy "Allowed participants can send messages" on public.dm_messages
for insert to authenticated with check (
  sender_id=(select auth.uid()) and exists(
    select 1 from public.dm_conversations c where c.id=conversation_id
    and (select auth.uid()) in (c.participant_low,c.participant_high)
    and (c.status='accepted' or (c.status='pending' and c.requested_by=(select auth.uid())))
  )
);
create policy "Senders can delete their own messages" on public.dm_messages
for delete to authenticated using (sender_id=(select auth.uid()));
create policy "Recipients can mark incoming messages read" on public.dm_messages
for update to authenticated using (
  sender_id <> (select auth.uid()) and exists(
    select 1 from public.dm_conversations c where c.id=conversation_id
    and (select auth.uid()) in (c.participant_low,c.participant_high)
  )
) with check (
  sender_id <> (select auth.uid()) and exists(
    select 1 from public.dm_conversations c where c.id=conversation_id
    and (select auth.uid()) in (c.participant_low,c.participant_high)
  )
);

create policy "Users manage their conversation settings" on public.dm_conversation_settings
for all to authenticated
using (user_id=(select auth.uid()) and exists(
  select 1 from public.dm_conversations c where c.id=conversation_id
  and (select auth.uid()) in (c.participant_low,c.participant_high)
))
with check (user_id=(select auth.uid()) and exists(
  select 1 from public.dm_conversations c where c.id=conversation_id
  and (select auth.uid()) in (c.participant_low,c.participant_high)
));
create policy "Users create own DM reports" on public.dm_reports
for insert to authenticated with check (
  reporter_id=(select auth.uid()) and reported_user_id <> reporter_id and exists(
    select 1 from public.dm_conversations c where c.id=conversation_id
    and (select auth.uid()) in (c.participant_low,c.participant_high)
    and reported_user_id in (c.participant_low,c.participant_high)
  )
);
create policy "Users view their own DM reports" on public.dm_reports
for select to authenticated using (reporter_id=(select auth.uid()));

create or replace function private.update_dm_conversation_activity()
returns trigger language plpgsql security definer set search_path=''
as $$
begin
  update public.dm_conversations
  set last_message_at=new.created_at,
      last_message_preview=left(new.body,160),
      updated_at=now()
  where id=new.conversation_id;
  return new;
end;
$$;
revoke all on function private.update_dm_conversation_activity() from public,anon,authenticated;
create trigger dm_message_activity after insert on public.dm_messages
for each row execute function private.update_dm_conversation_activity();

create or replace function public.start_direct_conversation(p_recipient_id uuid)
returns uuid
language plpgsql
security invoker
set search_path=''
as $$
declare
  me uuid := auth.uid();
  low_id uuid;
  high_id uuid;
  existing_id uuid;
  existing_status text;
  mutual boolean;
  result_id uuid;
begin
  if me is null then raise exception 'Authentication required'; end if;
  if p_recipient_id is null or p_recipient_id=me then raise exception 'Choose another creator'; end if;
  if not exists(select 1 from public.profiles where id=p_recipient_id) then raise exception 'Creator not found'; end if;
  low_id := least(me,p_recipient_id);
  high_id := greatest(me,p_recipient_id);
  select exists(
    select 1 from public.follows a join public.follows b
      on a.follower_id=b.following_id and a.following_id=b.follower_id
    where a.follower_id=me and a.following_id=p_recipient_id
  ) into mutual;
  select id,status into existing_id,existing_status from public.dm_conversations
    where participant_low=low_id and participant_high=high_id;
  if existing_id is not null then
    if existing_status='rejected' then
      update public.dm_conversations
        set status=case when mutual then 'accepted' else 'pending' end,
            requested_by=me,
            updated_at=now()
        where id=existing_id;
    end if;
    insert into public.dm_conversation_settings(conversation_id,user_id,is_hidden)
      values(existing_id,me,false)
      on conflict(conversation_id,user_id) do update set is_hidden=false,updated_at=now();
    return existing_id;
  end if;
  insert into public.dm_conversations(participant_low,participant_high,requested_by,status)
  values(low_id,high_id,me,case when mutual then 'accepted' else 'pending' end)
  returning id into result_id;
  return result_id;
exception when unique_violation then
  select id into result_id from public.dm_conversations
    where participant_low=least(me,p_recipient_id) and participant_high=greatest(me,p_recipient_id);
  return result_id;
end;
$$;
revoke all on function public.start_direct_conversation(uuid) from public,anon;
grant execute on function public.start_direct_conversation(uuid) to authenticated;

create or replace function private.guard_pending_dm_message()
returns trigger language plpgsql security definer set search_path=''
as $$
declare
  conversation_status text;
  request_owner uuid;
  prior_count integer;
begin
  select status, requested_by into conversation_status, request_owner
  from public.dm_conversations where id=new.conversation_id;
  if conversation_status='pending' then
    if request_owner <> new.sender_id then raise exception 'Accept the message request before replying'; end if;
    select count(*) into prior_count from public.dm_messages where conversation_id=new.conversation_id;
    if prior_count > 0 then raise exception 'Only one introductory message can be sent before the request is accepted'; end if;
  end if;
  return new;
end;
$$;
revoke all on function private.guard_pending_dm_message() from public,anon,authenticated;
create trigger dm_pending_request_message_guard before insert on public.dm_messages
for each row execute function private.guard_pending_dm_message();

create index if not exists dm_conversation_settings_user_idx on public.dm_conversation_settings(user_id);
create index if not exists dm_conversations_requested_by_idx on public.dm_conversations(requested_by);
create index if not exists dm_messages_sender_idx on public.dm_messages(sender_id);
create index if not exists dm_reports_reporter_idx on public.dm_reports(reporter_id);
create index if not exists dm_reports_reported_user_idx on public.dm_reports(reported_user_id);

drop policy if exists "Request recipient can decide" on public.dm_conversations;
drop policy if exists "Participants can restart rejected conversations" on public.dm_conversations;
create policy "Participants can update direct request state" on public.dm_conversations
for update to authenticated
using ((select auth.uid()) in (participant_low,participant_high)
  and ((status='pending' and requested_by <> (select auth.uid())) or status='rejected'))
with check ((select auth.uid()) in (participant_low,participant_high)
  and ((requested_by <> (select auth.uid()) and status in ('accepted','rejected'))
    or (requested_by=(select auth.uid()) and status in ('pending','accepted'))));

create or replace function private.guard_dm_conversation_update()
returns trigger language plpgsql set search_path=''
as $$
begin
  if new.status=old.status and new.requested_by=old.requested_by
    and new.participant_low=old.participant_low and new.participant_high=old.participant_high then
    return new;
  end if;
  if old.status='pending' and old.requested_by <> auth.uid() then
    if new.requested_by <> old.requested_by or new.status not in ('accepted','rejected') then
      raise exception 'Only the recipient can accept or reject this request';
    end if;
  elsif old.status='rejected' then
    if new.requested_by <> auth.uid() or new.status not in ('pending','accepted') then
      raise exception 'Only a participant can restart a rejected conversation';
    end if;
  else
    raise exception 'This conversation cannot be changed';
  end if;
  return new;
end;
$$;
revoke all on function private.guard_dm_conversation_update() from public,anon,authenticated;
create trigger dm_conversation_update_guard before update on public.dm_conversations
for each row execute function private.guard_dm_conversation_update();

create or replace function private.rebuild_dm_conversation_activity()
returns trigger language plpgsql security definer set search_path=''
as $$
declare
  latest_body text;
  latest_at timestamptz;
begin
  select body,created_at into latest_body,latest_at
  from public.dm_messages
  where conversation_id=old.conversation_id
  order by created_at desc,id desc
  limit 1;
  update public.dm_conversations
    set last_message_preview=left(latest_body,160),
        last_message_at=latest_at,
        updated_at=now()
    where id=old.conversation_id;
  return old;
end;
$$;
revoke all on function private.rebuild_dm_conversation_activity() from public,anon,authenticated;
drop trigger if exists dm_message_delete_activity on public.dm_messages;
create trigger dm_message_delete_activity after delete on public.dm_messages
for each row execute function private.rebuild_dm_conversation_activity();
