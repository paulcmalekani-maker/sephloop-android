-- Private metadata for the separately rendered, creator-watermarked download copy.
-- The clean playback object remains in videos.playback_storage_key.
alter table public.storage_objects
  drop constraint if exists storage_objects_object_kind_check;

alter table public.storage_objects
  add constraint storage_objects_object_kind_check
  check (object_kind in (
    'video_source',
    'video_playback',
    'video_download_watermarked',
    'video_thumbnail',
    'video_cover',
    'sound_audio',
    'story_media',
    'message_media',
    'other'
  ));

create table public.video_download_assets (
  video_id uuid primary key references public.videos(id) on delete cascade,
  storage_account_id uuid not null references public.storage_accounts(id),
  object_key text not null,
  status text not null default 'pending'
    check (status in ('pending','processing','ready','failed','pending_delete')),
  size_bytes bigint check (size_bytes is null or size_bytes >= 0),
  content_type text not null default 'video/mp4' check (content_type = 'video/mp4'),
  creator_username text not null check (char_length(creator_username) between 1 and 30),
  watermark_version text not null default 'moving-v1',
  last_error text,
  completed_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique (storage_account_id, object_key)
);

create index video_download_assets_status_idx
  on public.video_download_assets (status, updated_at);
create index video_download_assets_storage_account_idx
  on public.video_download_assets (storage_account_id, status);

alter table public.video_download_assets enable row level security;
revoke all on public.video_download_assets from anon, authenticated;
grant select, insert, update, delete on public.video_download_assets to service_role;
