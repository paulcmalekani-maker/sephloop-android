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



-- Message attachments, stickers and private media storage.
alter table public.dm_messages add column if not exists message_type text not null default 'text' check (message_type in ('text','image','video','audio','gif','sticker'));
alter table public.dm_messages add column if not exists media_path text;
alter table public.dm_messages add column if not exists media_mime text;
alter table public.dm_messages add column if not exists media_name text;
alter table public.dm_messages add column if not exists media_duration_ms integer;
alter table public.dm_messages add column if not exists media_size_bytes bigint;
alter table public.dm_messages alter column body drop not null;
alter table public.dm_messages drop constraint if exists dm_messages_body_check;
alter table public.dm_messages drop constraint if exists dm_messages_media_payload_check;
alter table public.dm_messages add constraint dm_messages_media_payload_check check (
 (message_type='text' and body is not null and char_length(body) between 1 and 4000)
 or (message_type='sticker' and body is not null and char_length(body) between 1 and 12 and media_path is null)
 or (message_type in ('image','video','audio','gif') and media_path is not null and media_mime is not null)
);
insert into storage.buckets(id,name,public,file_size_limit,allowed_mime_types)
values('dm-media','dm-media',false,52428800,array['image/jpeg','image/png','image/webp','image/gif','video/mp4','video/quicktime','audio/mp4','audio/mpeg','audio/ogg','audio/webm'])
on conflict(id) do update set public=false,file_size_limit=52428800,allowed_mime_types=excluded.allowed_mime_types;

-- Group conversations reuse the message table while keeping group membership explicit.
alter table public.dm_conversations add column if not exists conversation_type text not null default 'direct' check(conversation_type in ('direct','group'));
alter table public.dm_conversations add column if not exists group_name text;
drop index if exists public.dm_conversations_pair_uidx;
create unique index if not exists dm_conversations_pair_uidx on public.dm_conversations(participant_low,participant_high) where conversation_type='direct';
alter table public.dm_conversations drop constraint if exists dm_conversations_check;
alter table public.dm_conversations drop constraint if exists dm_conversations_check1;
alter table public.dm_conversations alter column participant_low drop not null;
alter table public.dm_conversations alter column participant_high drop not null;
alter table public.dm_conversations alter column requested_by drop not null;
alter table public.dm_conversations add constraint dm_conversations_participants_shape_check
check ((conversation_type='direct' and participant_low is not null and participant_high is not null and requested_by is not null and participant_low<participant_high)
or (conversation_type='group' and participant_low is null and participant_high is null and requested_by is not null and group_name is not null and char_length(group_name) between 1 and 60));

create table if not exists public.dm_conversation_members(
 conversation_id uuid not null references public.dm_conversations(id) on delete cascade,
 user_id uuid not null references public.profiles(id) on delete cascade,
 role text not null default 'member' check(role in ('owner','admin','member')),
 joined_at timestamptz not null default now(),
 primary key(conversation_id,user_id)
);
alter table public.dm_conversation_members enable row level security;
revoke all on public.dm_conversation_members from public,anon,authenticated;
grant select,insert,delete,update on public.dm_conversation_members to authenticated;
create policy "Members can read own membership" on public.dm_conversation_members for select to authenticated using (user_id=(select auth.uid()));
create policy "Group creator can add members" on public.dm_conversation_members for insert to authenticated
with check (user_id=(select auth.uid()) or exists(select 1 from public.dm_conversations c where c.id=conversation_id and c.conversation_type='group' and c.requested_by=(select auth.uid())));
create policy "Group admins manage membership" on public.dm_conversation_members for delete to authenticated
using (exists(select 1 from public.dm_conversation_members admin where admin.conversation_id=dm_conversation_members.conversation_id and admin.user_id=(select auth.uid()) and admin.role in ('owner','admin')));

drop policy if exists "Users create their own direct conversations" on public.dm_conversations;
create policy "Users create their own direct conversations" on public.dm_conversations for insert to authenticated
with check ((conversation_type='direct' and requested_by=(select auth.uid()) and (select auth.uid()) in (participant_low,participant_high))
 or (conversation_type='group' and requested_by=(select auth.uid()) and participant_low is null and participant_high is null));
drop policy if exists "Conversation participants can view conversations" on public.dm_conversations;
create policy "Conversation participants can view conversations" on public.dm_conversations for select to authenticated
using ((conversation_type='direct' and (select auth.uid()) in (participant_low,participant_high))
 or requested_by=(select auth.uid())
 or exists(select 1 from public.dm_conversation_members m where m.conversation_id=id and m.user_id=(select auth.uid())));

drop policy if exists "Participants can read messages" on public.dm_messages;
create policy "Participants can read messages" on public.dm_messages for select to authenticated using (
 exists(select 1 from public.dm_conversations c where c.id=conversation_id and (
  (c.conversation_type='direct' and (select auth.uid()) in (c.participant_low,c.participant_high))
  or exists(select 1 from public.dm_conversation_members m where m.conversation_id=c.id and m.user_id=(select auth.uid()))
 )));
drop policy if exists "Allowed participants can send messages" on public.dm_messages;
create policy "Allowed participants can send messages" on public.dm_messages for insert to authenticated with check (
 sender_id=(select auth.uid()) and exists(select 1 from public.dm_conversations c where c.id=conversation_id and (
  (c.conversation_type='direct' and (select auth.uid()) in (c.participant_low,c.participant_high) and
   (c.status='accepted' or (c.status='pending' and c.requested_by=(select auth.uid()))))
  or (c.conversation_type='group' and c.status='accepted' and exists(select 1 from public.dm_conversation_members m where m.conversation_id=c.id and m.user_id=(select auth.uid())))
 )));
drop policy if exists "Users manage their conversation settings" on public.dm_conversation_settings;
create policy "Users manage their conversation settings" on public.dm_conversation_settings for all to authenticated
using (user_id=(select auth.uid()) and exists(select 1 from public.dm_conversations c where c.id=conversation_id and (
 (c.conversation_type='direct' and (select auth.uid()) in (c.participant_low,c.participant_high))
 or exists(select 1 from public.dm_conversation_members m where m.conversation_id=c.id and m.user_id=(select auth.uid()))
)))
with check (user_id=(select auth.uid()) and exists(select 1 from public.dm_conversations c where c.id=conversation_id and (
 (c.conversation_type='direct' and (select auth.uid()) in (c.participant_low,c.participant_high))
 or exists(select 1 from public.dm_conversation_members m where m.conversation_id=c.id and m.user_id=(select auth.uid()))
)));

create or replace function public.create_group_conversation(p_name text,p_member_ids uuid[])
returns uuid language plpgsql security invoker set search_path=''
as $$
declare me uuid:=auth.uid(); group_id uuid; member_id uuid;
begin
 if me is null then raise exception 'Authentication required'; end if;
 if char_length(trim(p_name)) not between 1 and 60 then raise exception 'Group name must be 1 to 60 characters'; end if;
 if p_member_ids is null or cardinality(p_member_ids)<2 or cardinality(p_member_ids)>50 then raise exception 'A group needs 2 to 50 members'; end if;
 if not me=any(p_member_ids) then raise exception 'Include yourself in the group'; end if;
 insert into public.dm_conversations(conversation_type,group_name,requested_by,status)
 values('group',trim(p_name),me,'accepted') returning id into group_id;
 foreach member_id in array (select array_agg(distinct x) from unnest(p_member_ids) x) loop
  if not exists(select 1 from public.profiles where id=member_id) then raise exception 'A selected member does not exist'; end if;
  insert into public.dm_conversation_members(conversation_id,user_id,role)
  values(group_id,member_id,case when member_id=me then 'owner' else 'member' end);
 end loop;
 return group_id;
end $$;
revoke all on function public.create_group_conversation(text,uuid[]) from public,anon;
grant execute on function public.create_group_conversation(text,uuid[]) to authenticated;

-- Moderator queue is only visible to users granted a trusted app_metadata role.
alter table public.dm_reports add column if not exists status text not null default 'open' check (status in ('open','reviewing','resolved','dismissed'));
alter table public.dm_reports add column if not exists reviewed_by uuid references public.profiles(id);
alter table public.dm_reports add column if not exists reviewed_at timestamptz;
alter table public.dm_reports add column if not exists moderation_note text;
grant update(status,reviewed_by,reviewed_at,moderation_note) on public.dm_reports to authenticated;
create policy "Moderators can review DM reports" on public.dm_reports for select to authenticated
using ((auth.jwt()->'app_metadata'->>'role') in ('moderator','admin'));
create policy "Moderators can update DM reports" on public.dm_reports for update to authenticated
using ((auth.jwt()->'app_metadata'->>'role') in ('moderator','admin'))
with check ((auth.jwt()->'app_metadata'->>'role') in ('moderator','admin'));
create index if not exists dm_reports_status_created_idx on public.dm_reports(status,created_at desc);

-- Enable authenticated realtime message events.
do $$
begin
 if not exists(select 1 from pg_publication_tables where pubname='supabase_realtime' and schemaname='public' and tablename='dm_messages') then
  alter publication supabase_realtime add table public.dm_messages;
 end if;
end $$;



-- Group membership must remain the authorization source; a creator removed from a group must lose access.
drop policy if exists "Group creator can add members" on public.dm_conversation_members;
create policy "Group owners can add members" on public.dm_conversation_members for insert to authenticated
with check (
 (user_id=(select auth.uid()) and exists(select 1 from public.dm_conversations c where c.id=conversation_id and c.conversation_type='group' and c.requested_by=(select auth.uid())))
 or (user_id<>(select auth.uid()) and exists(select 1 from public.dm_conversation_members mine where mine.conversation_id=dm_conversation_members.conversation_id and mine.user_id=(select auth.uid()) and mine.role in ('owner','admin')))
);
drop policy if exists "Conversation participants can view conversations" on public.dm_conversations;
create policy "Conversation participants can view conversations" on public.dm_conversations for select to authenticated
using ((conversation_type='direct' and (select auth.uid()) in (participant_low,participant_high))
 or exists(select 1 from public.dm_conversation_members m where m.conversation_id=id and m.user_id=(select auth.uid())));
create or replace function public.create_group_conversation(p_name text,p_member_ids uuid[])
returns uuid language plpgsql security invoker set search_path=''
as $$
declare me uuid:=auth.uid(); group_id uuid; member_id uuid;
begin
 if me is null then raise exception 'Authentication required'; end if;
 if char_length(trim(p_name)) not between 1 and 60 then raise exception 'Group name must be 1 to 60 characters'; end if;
 if p_member_ids is null or cardinality(p_member_ids)<2 or cardinality(p_member_ids)>50 then raise exception 'A group needs 2 to 50 members'; end if;
 if not me=any(p_member_ids) then raise exception 'Include yourself in the group'; end if;
 insert into public.dm_conversations(conversation_type,group_name,requested_by,status)
 values('group',trim(p_name),me,'accepted') returning id into group_id;
 insert into public.dm_conversation_members(conversation_id,user_id,role) values(group_id,me,'owner');
 foreach member_id in array (select array_agg(distinct members.member_id) from unnest(p_member_ids) as members(member_id) where members.member_id<>me) loop
  if not exists(select 1 from public.profiles where id=member_id) then raise exception 'A selected member does not exist'; end if;
  insert into public.dm_conversation_members(conversation_id,user_id,role) values(group_id,member_id,'member');
 end loop;
 return group_id;
end $$;

-- Private media access is limited to direct participants or current group members.
create policy "DM participants upload private attachments" on storage.objects for insert to authenticated
with check (bucket_id='dm-media' and (
 (storage.foldername(name))[1] in (select c.id::text from public.dm_conversations c where c.conversation_type='direct' and (select auth.uid()) in (c.participant_low,c.participant_high) and c.status='accepted')
 or exists(select 1 from public.dm_conversation_members m where m.conversation_id::text=(storage.foldername(name))[1] and m.user_id=(select auth.uid()))
) and (storage.foldername(name))[2]=(select auth.uid())::text);
create policy "DM participants read private attachments" on storage.objects for select to authenticated
using (bucket_id='dm-media' and (
 (storage.foldername(name))[1] in (select c.id::text from public.dm_conversations c where c.conversation_type='direct' and (select auth.uid()) in (c.participant_low,c.participant_high))
 or exists(select 1 from public.dm_conversation_members m where m.conversation_id=(storage.foldername(name))[1]::uuid and m.user_id=(select auth.uid()))
));
create policy "DM owners delete private attachments" on storage.objects for delete to authenticated
using (bucket_id='dm-media' and (storage.foldername(name))[2]=(select auth.uid())::text);


-- Combine report read access and add the missing FK indexes.
drop policy if exists "Moderators can review DM reports" on public.dm_reports;
drop policy if exists "Users view their own DM reports" on public.dm_reports;
create policy "Reporters and moderators can view DM reports" on public.dm_reports for select to authenticated
using (reporter_id=(select auth.uid()) or ((select auth.jwt())->'app_metadata'->>'role') in ('moderator','admin'));
drop policy if exists "Moderators can update DM reports" on public.dm_reports;
create policy "Moderators can update DM reports" on public.dm_reports for update to authenticated
using (((select auth.jwt())->'app_metadata'->>'role') in ('moderator','admin'))
with check (((select auth.jwt())->'app_metadata'->>'role') in ('moderator','admin'));
create index if not exists dm_conversation_members_user_idx on public.dm_conversation_members(user_id);
create index if not exists dm_reports_reviewed_by_idx on public.dm_reports(reviewed_by);

drop policy if exists "Recipients can mark incoming messages read" on public.dm_messages;
create policy "Recipients can mark incoming messages read" on public.dm_messages for update to authenticated
using (sender_id<>(select auth.uid()) and exists(select 1 from public.dm_conversations c where c.id=conversation_id and (
 (c.conversation_type='direct' and (select auth.uid()) in (c.participant_low,c.participant_high))
 or exists(select 1 from public.dm_conversation_members m where m.conversation_id=c.id and m.user_id=(select auth.uid()))
)))
with check (sender_id<>(select auth.uid()) and exists(select 1 from public.dm_conversations c where c.id=conversation_id and (
 (c.conversation_type='direct' and (select auth.uid()) in (c.participant_low,c.participant_high))
 or exists(select 1 from public.dm_conversation_members m where m.conversation_id=c.id and m.user_id=(select auth.uid()))
)));


-- Insert the group owner membership in a private trigger so clients cannot self-join arbitrary groups.
create or replace function private.add_group_creator_membership()
returns trigger language plpgsql security definer set search_path=''
as $$
begin
 if new.conversation_type='group' then
  if new.requested_by is distinct from auth.uid() then raise exception 'Only the authenticated group creator can create a group'; end if;
  insert into public.dm_conversation_members(conversation_id,user_id,role) values(new.id,new.requested_by,'owner');
 end if;
 return new;
end;
$$;
revoke all on function private.add_group_creator_membership() from public,anon,authenticated;
drop trigger if exists dm_group_creator_membership on public.dm_conversations;
create trigger dm_group_creator_membership after insert on public.dm_conversations
for each row execute function private.add_group_creator_membership();

drop policy if exists "Group owners can add members" on public.dm_conversation_members;
create policy "Group owners can add members" on public.dm_conversation_members for insert to authenticated
with check (user_id<>(select auth.uid()) and exists(
 select 1 from public.dm_conversation_members mine where mine.conversation_id=dm_conversation_members.conversation_id
 and mine.user_id=(select auth.uid()) and mine.role in ('owner','admin')
));
create or replace function public.create_group_conversation(p_name text,p_member_ids uuid[])
returns uuid language plpgsql security invoker set search_path=''
as $$
declare me uuid:=auth.uid(); group_id uuid; member_id uuid;
begin
 if me is null then raise exception 'Authentication required'; end if;
 if char_length(trim(p_name)) not between 1 and 60 then raise exception 'Group name must be 1 to 60 characters'; end if;
 if p_member_ids is null or cardinality(p_member_ids)<2 or cardinality(p_member_ids)>50 then raise exception 'A group needs 2 to 50 members'; end if;
 if not me=any(p_member_ids) then raise exception 'Include yourself in the group'; end if;
 insert into public.dm_conversations(conversation_type,group_name,requested_by,status)
 values('group',trim(p_name),me,'accepted') returning id into group_id;
 foreach member_id in array (select array_agg(distinct members.member_id) from unnest(p_member_ids) as members(member_id) where members.member_id<>me) loop
  if not exists(select 1 from public.profiles where id=member_id) then raise exception 'A selected member does not exist'; end if;
  insert into public.dm_conversation_members(conversation_id,user_id,role) values(group_id,member_id,'member');
 end loop;
 return group_id;
end $$;

 
-- Group management: expose the member directory only to current members and
-- allow owner/admin management without recursive RLS policy evaluation.
create or replace function private.dm_group_role(p_conversation_id uuid, p_user_id uuid)
returns text language sql stable security definer set search_path=''
as $$
  select m.role from public.dm_conversation_members m
  where m.conversation_id=p_conversation_id and m.user_id=p_user_id
$$;
revoke all on function private.dm_group_role(uuid,uuid) from public, anon;
grant execute on function private.dm_group_role(uuid,uuid) to authenticated;

drop policy if exists "Group members can read membership directory" on public.dm_conversation_members;
create policy "Group members can read membership directory" on public.dm_conversation_members
for select to authenticated
using (user_id=(select auth.uid()) or private.dm_group_role(conversation_id,(select auth.uid())) is not null);

drop policy if exists "Group admins can add members" on public.dm_conversation_members;
create policy "Group admins can add members" on public.dm_conversation_members
for insert to authenticated
with check (user_id<>(select auth.uid()) and private.dm_group_role(conversation_id,(select auth.uid())) in ('owner','admin'));

drop policy if exists "Group admins or members can remove membership" on public.dm_conversation_members;
create policy "Group admins or members can remove membership" on public.dm_conversation_members
for delete to authenticated
using (user_id=(select auth.uid()) or private.dm_group_role(conversation_id,(select auth.uid())) in ('owner','admin'));

drop policy if exists "Group admins can rename groups" on public.dm_conversations;
create policy "Group admins can rename groups" on public.dm_conversations
for update to authenticated
using (conversation_type='group' and private.dm_group_role(id,(select auth.uid())) in ('owner','admin'))
with check (conversation_type='group' and private.dm_group_role(id,(select auth.uid())) in ('owner','admin'));

 
-- Private group avatars, readable only by current group members.
alter table public.dm_conversations add column if not exists group_avatar_path text;
insert into storage.buckets(id,name,public,file_size_limit,allowed_mime_types)
values('dm-group-media','dm-group-media',false,5242880,array['image/jpeg','image/png','image/webp'])
on conflict(id) do update set public=false,file_size_limit=5242880,allowed_mime_types=excluded.allowed_mime_types;
drop policy if exists "Group members upload group avatars" on storage.objects;
create policy "Group members upload group avatars" on storage.objects for insert to authenticated
with check (bucket_id='dm-group-media' and (storage.foldername(name))[1] in
 (select m.conversation_id::text from public.dm_conversation_members m where m.user_id=(select auth.uid()) and m.role in ('owner','admin')));
drop policy if exists "Group members read group avatars" on storage.objects;
create policy "Group members read group avatars" on storage.objects for select to authenticated
using (bucket_id='dm-group-media' and (storage.foldername(name))[1] in
 (select m.conversation_id::text from public.dm_conversation_members m where m.user_id=(select auth.uid())));
drop policy if exists "Group admins delete group avatars" on storage.objects;
create policy "Group admins delete group avatars" on storage.objects for delete to authenticated
using (bucket_id='dm-group-media' and (storage.foldername(name))[1] in
 (select m.conversation_id::text from public.dm_conversation_members m where m.user_id=(select auth.uid()) and m.role in ('owner','admin')));


-- FCM device registrations: tokens are private to their authenticated owner.
create table if not exists public.device_push_tokens(
 token text primary key,
 user_id uuid not null references public.profiles(id) on delete cascade,
 platform text not null default 'android' check(platform in ('android')),
 updated_at timestamptz not null default now()
);
alter table public.device_push_tokens enable row level security;
revoke all on public.device_push_tokens from public, anon, authenticated;
grant select,insert,update,delete on public.device_push_tokens to authenticated;
drop policy if exists "Users manage their own push tokens" on public.device_push_tokens;
create policy "Users manage their own push tokens" on public.device_push_tokens
for all to authenticated
using (user_id=(select auth.uid()))
with check (user_id=(select auth.uid()));
create index if not exists device_push_tokens_user_idx on public.device_push_tokens(user_id);
