-- Original-media publishing: one video OR one photo per post.
-- Posts remain in public.videos so existing likes, comments, bookmarks and visibility rules keep working.

alter table public.videos
  add column if not exists media_type text not null default 'video';

alter table public.videos
  drop constraint if exists videos_duration_seconds_check,
  drop constraint if exists videos_mime_type_check;

alter table public.videos
  add constraint videos_duration_seconds_check
    check (duration_seconds >= 0 and duration_seconds <= 600),
  add constraint videos_media_type_check
    check (media_type in ('video', 'image')),
  add constraint videos_mime_type_check
    check (
      mime_type is null
      or (media_type = 'video' and mime_type in ('video/mp4', 'video/quicktime', 'video/webm'))
      or (media_type = 'image' and mime_type in ('image/jpeg', 'image/png', 'image/webp'))
    );

-- A single original object is now the published asset. No processing queue or rendered copies.
drop trigger if exists videos_enqueue_processing on public.videos;
drop function if exists private.enqueue_video_processing_job();
drop function if exists public.claim_video_processing_job();
drop function if exists public.complete_video_processing_job(uuid, text, text);
drop function if exists public.fail_video_processing_job(uuid, text, boolean);
drop table if exists public.video_processing_jobs;

-- Download links now point to the original source object, so the watermark asset table is obsolete.
drop table if exists public.video_download_assets;

alter table public.storage_objects
  drop constraint if exists storage_objects_object_kind_check;

alter table public.storage_objects
  add constraint storage_objects_object_kind_check
  check (object_kind in (
    'video_source',
    'post_media',
    'video_playback',
    'video_download_watermarked',
    'video_thumbnail',
    'video_cover',
    'sound_audio',
    'story_media',
    'message_media',
    'other'
  ));

create index if not exists videos_profile_gallery_idx
  on public.videos (user_id, created_at desc, id desc)
  where status = 'published';
