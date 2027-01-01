-- Index storage-related foreign keys used by upload, download and cleanup queries.
create index if not exists videos_storage_account_id_idx
  on public.videos (storage_account_id);

create index if not exists videos_storage_reservation_id_idx
  on public.videos (storage_reservation_id)
  where storage_reservation_id is not null;

create index if not exists sounds_storage_account_id_idx
  on public.sounds (storage_account_id);
