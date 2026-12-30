create table if not exists public.sounds (
  id uuid primary key default gen_random_uuid(),
  source_video_id uuid not null unique references public.videos(id) on delete cascade,
  creator_id uuid not null references public.profiles(id) on delete cascade,
  title text not null default 'Original sound',
  audio_storage_key text not null unique,
  duration_seconds numeric(8,2) not null check (duration_seconds > 0 and duration_seconds <= 600),
  use_count bigint not null default 0 check (use_count >= 0),
  created_at timestamptz not null default now()
);
alter table public.videos add column if not exists sound_id uuid references public.sounds(id) on delete set null;
create index if not exists sounds_created_idx on public.sounds(created_at desc);
create index if not exists sounds_creator_idx on public.sounds(creator_id, created_at desc);
create index if not exists videos_sound_idx on public.videos(sound_id) where sound_id is not null;
alter table public.sounds enable row level security;
grant select on public.sounds to anon, authenticated;
create policy "Public sounds are discoverable" on public.sounds for select to anon, authenticated using (
  exists (select 1 from public.videos v where v.id = sounds.source_video_id and v.status = 'published' and v.visibility = 'public')
  or creator_id = (select auth.uid())
);
create or replace function private.bump_sound_usage()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
  if new.sound_id is not null and (tg_op = 'INSERT' or old.sound_id is distinct from new.sound_id) then
    update public.sounds set use_count = use_count + 1 where id = new.sound_id;
  end if;
  return new;
end;
$$;
revoke all on function private.bump_sound_usage() from public, anon, authenticated;
drop trigger if exists videos_sound_usage on public.videos;
create trigger videos_sound_usage after insert or update of sound_id on public.videos for each row execute function private.bump_sound_usage();
