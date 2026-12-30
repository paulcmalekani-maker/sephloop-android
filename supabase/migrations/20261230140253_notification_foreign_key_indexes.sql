create index if not exists notifications_actor_idx
  on public.notifications(actor_id)
  where actor_id is not null;

create index if not exists notifications_video_idx
  on public.notifications(video_id)
  where video_id is not null;

create index if not exists notifications_comment_idx
  on public.notifications(comment_id)
  where comment_id is not null;
