-- Record the exact phone-generated thumbnail size so completion can verify
-- all three uploaded objects before publishing a video.
alter table public.videos
  add column if not exists thumbnail_size_bytes bigint;

alter table public.videos
  drop constraint if exists videos_thumbnail_size_bytes_check;

alter table public.videos
  add constraint videos_thumbnail_size_bytes_check
  check (
    thumbnail_size_bytes is null
    or thumbnail_size_bytes between 1 and 5242880
  );
