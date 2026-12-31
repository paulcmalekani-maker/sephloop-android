create or replace function public.can_receive_live_broadcast(p_stream_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select auth.uid() is not null and exists (
    select 1 from public.live_streams s
    where s.id = p_stream_id and s.status = 'live' and (
      s.host_id = auth.uid()
      or exists (select 1 from public.live_moderators m where m.stream_id = s.id and m.user_id = auth.uid())
      or exists (select 1 from public.live_guest_requests g where g.stream_id = s.id and g.guest_id = auth.uid() and g.status = 'approved')
      or (s.visibility = 'public')
      or (s.visibility = 'followers' and exists (
        select 1 from public.follows f where f.follower_id = auth.uid() and f.following_id = s.host_id
      ))
    )
  ) and not exists (
    select 1 from public.live_bans b where b.stream_id = p_stream_id and b.user_id = auth.uid()
  );
$$;
revoke all on function public.can_receive_live_broadcast(uuid) from public, anon;
grant execute on function public.can_receive_live_broadcast(uuid) to authenticated;

drop policy if exists live_stream_viewers_receive_private_broadcasts on realtime.messages;
create policy live_stream_viewers_receive_private_broadcasts
on realtime.messages for select to authenticated
using (
  extension = 'broadcast'
  and realtime.topic() like 'live:%'
  and public.can_receive_live_broadcast(substring(realtime.topic() from 6)::uuid)
);

create or replace function public.broadcast_live_comment_change()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if TG_OP = 'INSERT' then
    perform realtime.send(
      jsonb_build_object('id', NEW.id, 'user_id', NEW.user_id, 'body', NEW.body, 'created_at', NEW.created_at),
      'new_comment', 'live:' || NEW.stream_id::text, true
    );
  elsif NEW.is_hidden and not OLD.is_hidden then
    perform realtime.send(
      jsonb_build_object('id', NEW.id),
      'comment_hidden', 'live:' || NEW.stream_id::text, true
    );
  end if;
  return NEW;
end;
$$;
revoke all on function public.broadcast_live_comment_change() from public, anon, authenticated;
drop trigger if exists live_comments_broadcast_changes on public.live_comments;
create trigger live_comments_broadcast_changes
after insert or update of is_hidden on public.live_comments
for each row execute function public.broadcast_live_comment_change();

create or replace function public.broadcast_live_engagement_change()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if TG_TABLE_NAME = 'live_reactions' then
    perform realtime.send(
      jsonb_build_object(
        'id', NEW.id::text,
        'user_id', NEW.user_id,
        'emoji', NEW.emoji,
        'created_at', NEW.created_at
      ),
      'new_reaction',
      'live:' || NEW.stream_id::text,
      true
    );
  elsif TG_TABLE_NAME = 'live_gifts' then
    perform realtime.send(
      jsonb_build_object(
        'id', NEW.id::text,
        'user_id', NEW.sender_id,
        'gift_code', NEW.gift_code,
        'created_at', NEW.created_at
      ),
      'new_gift',
      'live:' || NEW.stream_id::text,
      true
    );
  end if;
  return NEW;
end;
$$;
revoke all on function public.broadcast_live_engagement_change() from public, anon, authenticated;

drop trigger if exists live_reactions_broadcast_changes on public.live_reactions;
create trigger live_reactions_broadcast_changes
after insert on public.live_reactions
for each row execute function public.broadcast_live_engagement_change();

drop trigger if exists live_gifts_broadcast_changes on public.live_gifts;
create trigger live_gifts_broadcast_changes
after insert on public.live_gifts
for each row execute function public.broadcast_live_engagement_change();
