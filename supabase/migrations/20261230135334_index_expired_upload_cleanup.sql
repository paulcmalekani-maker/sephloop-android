create index if not exists videos_expired_uploads_idx
on public.videos (upload_expires_at)
where status = 'processing' and upload_completed_at is null;
