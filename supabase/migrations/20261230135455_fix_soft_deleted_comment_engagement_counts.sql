-- Keep videos.comment_count equal to visible (non-deleted) comments.
-- Comments use soft deletion, so the INSERT/DELETE-only engagement trigger
-- otherwise leaves the counter inflated after a comment is hidden.
create or replace function private.bump_video_engagement()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if tg_table_name = 'video_likes' then
    if tg_op = 'INSERT' then
      update public.videos
      set like_count = like_count + 1
      where id = new.video_id;
      return new;
    else
      update public.videos
      set like_count = greatest(0, like_count - 1)
      where id = old.video_id;
      return old;
    end if;
  elsif tg_table_name = 'comments' then
    if tg_op = 'INSERT' then
      if not new.is_deleted then
        update public.videos
        set comment_count = comment_count + 1
        where id = new.video_id;
      end if;
      return new;
    elsif tg_op = 'DELETE' then
      if not old.is_deleted then
        update public.videos
        set comment_count = greatest(0, comment_count - 1)
        where id = old.video_id;
      end if;
      return old;
    elsif tg_op = 'UPDATE' then
      if old.is_deleted is distinct from new.is_deleted then
        if new.is_deleted then
          update public.videos
          set comment_count = greatest(0, comment_count - 1)
          where id = new.video_id;
        else
          update public.videos
          set comment_count = comment_count + 1
          where id = new.video_id;
        end if;
      end if;
      return new;
    end if;
  elsif tg_table_name = 'video_views' and tg_op = 'INSERT' then
    update public.videos
    set view_count = view_count + 1
    where id = new.video_id;
    return new;
  end if;
  return null;
end;
$$;

drop trigger if exists comments_engagement_soft_delete on public.comments;
create trigger comments_engagement_soft_delete
after update of is_deleted on public.comments
for each row execute function private.bump_video_engagement();
