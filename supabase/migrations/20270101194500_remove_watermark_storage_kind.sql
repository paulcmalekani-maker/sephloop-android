-- The first-build publishing path stores only original media.
-- No watermarked-download objects remain in the inventory.
do $$
begin
  if exists (
    select 1 from public.storage_objects
    where object_kind = 'video_download_watermarked'
  ) then
    raise exception 'Watermarked storage objects remain; clean them up before removing this object kind.';
  end if;
end
$$;

alter table public.storage_objects
  drop constraint if exists storage_objects_object_kind_check;

alter table public.storage_objects
  add constraint storage_objects_object_kind_check
  check (object_kind in (
    'video_source',
    'post_media',
    'video_playback',
    'video_thumbnail',
    'video_cover',
    'sound_audio',
    'story_media',
    'message_media',
    'other'
  ));
