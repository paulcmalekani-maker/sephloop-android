alter table public.creator_stories add column if not exists storage_key text;
create index if not exists creator_stories_storage_key_idx on public.creator_stories(storage_key) where storage_key is not null;
