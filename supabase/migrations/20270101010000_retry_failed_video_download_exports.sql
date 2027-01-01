alter table public.video_download_assets
  add column if not exists attempt_count integer not null default 0
    check (attempt_count >= 0),
  add column if not exists next_retry_at timestamptz;

update public.video_download_assets
set next_retry_at = now()
where status = 'failed'
  and next_retry_at is null
  and attempt_count < 8;

create index if not exists video_download_assets_retry_idx
  on public.video_download_assets (next_retry_at)
  where status = 'failed' and attempt_count < 8;
