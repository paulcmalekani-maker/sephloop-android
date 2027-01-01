drop function if exists public.set_comment_pinned(uuid, boolean);

revoke update on public.comments from authenticated;
grant update (body, is_deleted, is_pinned) on public.comments to authenticated;

drop policy if exists "Video creators can pin comments" on public.comments;
create policy "Video creators can pin comments"
on public.comments for update to authenticated
using (
  exists (
    select 1 from public.videos v
    where v.id = comments.video_id
      and v.user_id = (select auth.uid())
  )
)
with check (
  exists (
    select 1 from public.videos v
    where v.id = comments.video_id
      and v.user_id = (select auth.uid())
  )
);

create or replace function private.validate_comment_update()
returns trigger
language plpgsql
security invoker
set search_path = ''
as $$
declare
  creator_id uuid;
begin
  if new.body is distinct from old.body
     or new.is_deleted is distinct from old.is_deleted then
    if old.user_id is distinct from (select auth.uid()) then
      raise exception 'You can only edit or delete your own comment.';
    end if;
  end if;

  if new.is_pinned is distinct from old.is_pinned then
    select v.user_id into creator_id
    from public.videos v
    where v.id = old.video_id;

    if creator_id is distinct from (select auth.uid()) then
      raise exception 'Only the video creator can pin or unpin comments.';
    end if;
  end if;

  return new;
end;
$$;

revoke all on function private.validate_comment_update() from public, anon, authenticated;
drop trigger if exists comments_validate_update on public.comments;
create trigger comments_validate_update
before update on public.comments
for each row execute function private.validate_comment_update();

create index if not exists comment_reports_reporter_idx
  on public.comment_reports(reporter_id);
