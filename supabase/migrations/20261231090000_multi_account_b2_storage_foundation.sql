-- Multi-account Backblaze B2 storage foundation.
-- Account 1 preserves the existing B2 connection. Additional accounts remain
-- disabled until their terms, credentials, limits, and usage have been verified.

create table if not exists public.storage_accounts (
  id uuid primary key default gen_random_uuid(),
  account_code text not null unique
    check (account_code ~ '^[a-z0-9_]{2,40}$'),
  display_name text not null,
  endpoint text,
  region text,
  bucket text,
  credential_prefix text not null
    check (credential_prefix ~ '^[A-Z][A-Z0-9_]{1,50}$'),
  provider_authorized boolean not null default false,
  is_primary boolean not null default false,
  enabled boolean not null default false,
  allocation_enabled boolean not null default false,
  health_status text not null default 'unconfigured'
    check (health_status in ('unconfigured','healthy','degraded','unavailable','disabled')),
  allocation_limit_bytes bigint
    check (allocation_limit_bytes is null or allocation_limit_bytes > 0),
  used_bytes bigint not null default 0 check (used_bytes >= 0),
  reserved_bytes bigint not null default 0 check (reserved_bytes >= 0),
  usage_reconciled_at timestamptz,
  last_selected_at timestamptz,
  last_health_check_at timestamptz,
  last_health_error text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  check (not allocation_enabled or enabled),
  check (not allocation_enabled or provider_authorized),
  check (not is_primary or enabled)
);

create unique index if not exists storage_accounts_one_primary_idx
  on public.storage_accounts (is_primary) where is_primary;

insert into public.storage_accounts (
  id, account_code, display_name, credential_prefix, provider_authorized,
  is_primary, enabled, allocation_enabled, health_status
)
values (
  '00000000-0000-0000-0000-000000000001',
  'b2_primary',
  'Primary Backblaze B2',
  'B2',
  true,
  true,
  true,
  true,
  'healthy'
)
on conflict (account_code) do nothing;

create table if not exists public.storage_reservations (
  id uuid primary key default gen_random_uuid(),
  storage_account_id uuid not null references public.storage_accounts(id),
  video_id uuid,
  requested_bytes bigint not null check (requested_bytes > 0),
  actual_bytes bigint check (actual_bytes is null or actual_bytes >= 0),
  status text not null default 'reserved'
    check (status in ('reserved','committed','released','expired')),
  expires_at timestamptz not null,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists storage_reservations_expiry_idx
  on public.storage_reservations (expires_at)
  where status = 'reserved';

create index if not exists storage_reservations_account_idx
  on public.storage_reservations (storage_account_id, status);

create table if not exists public.storage_objects (
  id uuid primary key default gen_random_uuid(),
  storage_account_id uuid not null references public.storage_accounts(id),
  video_id uuid references public.videos(id) on delete set null,
  object_key text not null,
  object_kind text not null
    check (object_kind in (
      'video_source','video_playback','video_thumbnail','video_cover',
      'sound_audio','story_media','message_media','other'
    )),
  size_bytes bigint check (size_bytes is null or size_bytes >= 0),
  content_type text,
  status text not null default 'present'
    check (status in ('present','pending_delete','deleted','missing')),
  last_verified_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique (storage_account_id, object_key)
);

create index if not exists storage_objects_video_idx
  on public.storage_objects (video_id) where video_id is not null;
create index if not exists storage_objects_account_status_idx
  on public.storage_objects (storage_account_id, status);

alter table public.videos
  add column if not exists storage_account_id uuid,
  add column if not exists storage_reservation_id uuid
    references public.storage_reservations(id);

alter table public.sounds
  add column if not exists storage_account_id uuid;

update public.videos
set storage_account_id = '00000000-0000-0000-0000-000000000001'
where storage_account_id is null;

update public.sounds s
set storage_account_id = coalesce(
  (select v.storage_account_id from public.videos v where v.id = s.source_video_id),
  '00000000-0000-0000-0000-000000000001'::uuid
)
where s.storage_account_id is null;

alter table public.videos
  alter column storage_account_id set default '00000000-0000-0000-0000-000000000001',
  alter column storage_account_id set not null;
alter table public.sounds
  alter column storage_account_id set default '00000000-0000-0000-0000-000000000001',
  alter column storage_account_id set not null;

do $$
begin
  if not exists (
    select 1 from pg_constraint
    where conname = 'videos_storage_account_id_fkey'
      and conrelid = 'public.videos'::regclass
  ) then
    alter table public.videos
      add constraint videos_storage_account_id_fkey
      foreign key (storage_account_id) references public.storage_accounts(id);
  end if;
  if not exists (
    select 1 from pg_constraint
    where conname = 'sounds_storage_account_id_fkey'
      and conrelid = 'public.sounds'::regclass
  ) then
    alter table public.sounds
      add constraint sounds_storage_account_id_fkey
      foreign key (storage_account_id) references public.storage_accounts(id);
  end if;
end;
$$;

-- Preserve an inventory trail for existing objects. Unknown object sizes stay
-- NULL until a full bucket reconciliation measures them.
insert into public.storage_objects (
  storage_account_id, video_id, object_key, object_kind, size_bytes, status
)
select v.storage_account_id, v.id, v.storage_key, 'video_source',
       v.file_size_bytes, 'present'
from public.videos v
where nullif(v.storage_key, '') is not null
on conflict (storage_account_id, object_key) do nothing;

insert into public.storage_objects (
  storage_account_id, video_id, object_key, object_kind, size_bytes, status
)
select v.storage_account_id, v.id, v.playback_storage_key, 'video_playback',
       null, 'present'
from public.videos v
where nullif(v.playback_storage_key, '') is not null
on conflict (storage_account_id, object_key) do nothing;

insert into public.storage_objects (
  storage_account_id, video_id, object_key, object_kind, size_bytes, status
)
select v.storage_account_id, v.id, v.thumbnail_storage_key,
       case when v.thumbnail_storage_key like '%/custom-cover.jpg'
            then 'video_cover' else 'video_thumbnail' end,
       null, 'present'
from public.videos v
where nullif(v.thumbnail_storage_key, '') is not null
on conflict (storage_account_id, object_key) do nothing;

insert into public.storage_objects (
  storage_account_id, video_id, object_key, object_kind, size_bytes, status
)
select s.storage_account_id, s.source_video_id, s.audio_storage_key,
       'sound_audio', null, 'present'
from public.sounds s
where nullif(s.audio_storage_key, '') is not null
on conflict (storage_account_id, object_key) do nothing;

update public.storage_accounts a
set used_bytes = coalesce((
  select sum(o.size_bytes)
  from public.storage_objects o
  where o.storage_account_id = a.id
    and o.status = 'present'
    and o.size_bytes is not null
), 0),
updated_at = now()
where a.is_primary = true;

alter table public.storage_accounts enable row level security;
alter table public.storage_reservations enable row level security;
alter table public.storage_objects enable row level security;

revoke all on public.storage_accounts from anon, authenticated;
revoke all on public.storage_reservations from anon, authenticated;
revoke all on public.storage_objects from anon, authenticated;
grant select, insert, update, delete on public.storage_accounts to service_role;
grant select, insert, update, delete on public.storage_reservations to service_role;
grant select, insert, update, delete on public.storage_objects to service_role;

create or replace function public.reserve_b2_storage(
  p_requested_bytes bigint,
  p_video_id uuid default null,
  p_expires_at timestamptz default (now() + interval '10 minutes')
)
returns table (
  reservation_id uuid,
  storage_account_id uuid,
  account_code text,
  endpoint text,
  region text,
  bucket text,
  credential_prefix text
)
language plpgsql
security invoker
set search_path = ''
as $$
declare
  v_active_count integer;
  v_unconfigured_count integer;
  v_account public.storage_accounts%rowtype;
  v_reservation_id uuid;
begin
  if p_requested_bytes is null or p_requested_bytes <= 0 then
    raise exception 'invalid_storage_reservation_size';
  end if;
  if p_expires_at is null or p_expires_at <= now() then
    raise exception 'invalid_storage_reservation_expiry';
  end if;

  -- Serialize allocation decisions so concurrent uploads cannot over-reserve.
  perform pg_advisory_xact_lock(771234567890123::bigint);

  select count(*)::integer,
         count(*) filter (
           where allocation_limit_bytes is null
              or usage_reconciled_at is null
         )::integer
  into v_active_count, v_unconfigured_count
  from public.storage_accounts
  where enabled = true
    and allocation_enabled = true
    and provider_authorized = true
    and health_status = 'healthy';

  if v_active_count = 0 then
    raise exception 'no_healthy_storage_accounts';
  end if;

  if v_active_count > 1 and v_unconfigured_count > 0 then
    raise exception 'storage_capacity_configuration_required';
  end if;

  select a.*
  into v_account
  from public.storage_accounts a
  where a.enabled = true
    and a.allocation_enabled = true
    and a.provider_authorized = true
    and a.health_status = 'healthy'
    and (
      (v_active_count = 1 and a.allocation_limit_bytes is null)
      or (
        a.allocation_limit_bytes is not null
        and a.usage_reconciled_at is not null
        and a.used_bytes + a.reserved_bytes + p_requested_bytes
            <= a.allocation_limit_bytes
      )
    )
  order by
    case when a.allocation_limit_bytes is null then 0
         else (a.used_bytes + a.reserved_bytes)::numeric
              / a.allocation_limit_bytes::numeric
    end asc,
    a.last_selected_at asc nulls first,
    a.created_at asc,
    a.id asc
  limit 1
  for update;

  if not found then
    raise exception 'no_storage_capacity_available';
  end if;

  insert into public.storage_reservations (
    storage_account_id, video_id, requested_bytes, expires_at
  )
  values (
    v_account.id, p_video_id, p_requested_bytes, p_expires_at
  )
  returning id into v_reservation_id;

  update public.storage_accounts
  set reserved_bytes = reserved_bytes + p_requested_bytes,
      last_selected_at = now(),
      updated_at = now()
  where id = v_account.id;

  return query
  select v_reservation_id, v_account.id, v_account.account_code,
         v_account.endpoint, v_account.region, v_account.bucket,
         v_account.credential_prefix;
end;
$$;

create or replace function public.finalize_b2_storage_reservation(
  p_reservation_id uuid,
  p_actual_bytes bigint,
  p_objects jsonb
)
returns void
language plpgsql
security invoker
set search_path = ''
as $$
declare
  v_reservation public.storage_reservations%rowtype;
  v_object jsonb;
begin
  if p_actual_bytes is null or p_actual_bytes < 0
     or jsonb_typeof(coalesce(p_objects, '[]'::jsonb)) <> 'array' then
    raise exception 'invalid_storage_reservation_completion';
  end if;

  select * into v_reservation
  from public.storage_reservations
  where id = p_reservation_id
  for update;

  if not found then
    raise exception 'storage_reservation_not_found';
  end if;
  if v_reservation.status = 'committed' then
    return;
  end if;
  if v_reservation.status <> 'reserved' then
    raise exception 'storage_reservation_not_active';
  end if;
  if p_actual_bytes > v_reservation.requested_bytes then
    raise exception 'storage_reservation_size_exceeded';
  end if;

  update public.storage_accounts
  set reserved_bytes = greatest(0, reserved_bytes - v_reservation.requested_bytes),
      used_bytes = used_bytes + p_actual_bytes,
      updated_at = now()
  where id = v_reservation.storage_account_id;

  update public.storage_reservations
  set status = 'committed',
      actual_bytes = p_actual_bytes,
      updated_at = now()
  where id = p_reservation_id;

  for v_object in select value from jsonb_array_elements(coalesce(p_objects, '[]'::jsonb))
  loop
    insert into public.storage_objects (
      storage_account_id, video_id, object_key, object_kind,
      size_bytes, content_type, status, last_verified_at
    )
    values (
      v_reservation.storage_account_id,
      v_reservation.video_id,
      v_object ->> 'object_key',
      v_object ->> 'object_kind',
      nullif(v_object ->> 'size_bytes', '')::bigint,
      nullif(v_object ->> 'content_type', ''),
      'present',
      now()
    )
    on conflict (storage_account_id, object_key) do update
      set video_id = excluded.video_id,
          object_kind = excluded.object_kind,
          size_bytes = excluded.size_bytes,
          content_type = excluded.content_type,
          status = 'present',
          last_verified_at = now(),
          updated_at = now();
  end loop;
end;
$$;

create or replace function public.release_b2_storage_reservation(
  p_reservation_id uuid,
  p_expired boolean default false
)
returns void
language plpgsql
security invoker
set search_path = ''
as $$
declare
  v_reservation public.storage_reservations%rowtype;
begin
  select * into v_reservation
  from public.storage_reservations
  where id = p_reservation_id
  for update;

  if not found or v_reservation.status <> 'reserved' then
    return;
  end if;

  update public.storage_accounts
  set reserved_bytes = greatest(0, reserved_bytes - v_reservation.requested_bytes),
      updated_at = now()
  where id = v_reservation.storage_account_id;

  update public.storage_reservations
  set status = case when p_expired then 'expired' else 'released' end,
      updated_at = now()
  where id = p_reservation_id;
end;
$$;

create or replace function public.record_b2_storage_object(
  p_storage_account_id uuid,
  p_object_key text,
  p_object_kind text,
  p_size_bytes bigint,
  p_content_type text default null,
  p_video_id uuid default null
)
returns void
language plpgsql
security invoker
set search_path = ''
as $$
declare
  v_old_size bigint := 0;
  v_old_present boolean := false;
begin
  if p_object_key is null or length(p_object_key) = 0
     or p_size_bytes is null or p_size_bytes < 0 then
    raise exception 'invalid_storage_object';
  end if;

  perform 1 from public.storage_accounts
  where id = p_storage_account_id
  for update;
  if not found then
    raise exception 'storage_account_not_found';
  end if;

  select coalesce(size_bytes, 0), status = 'present'
  into v_old_size, v_old_present
  from public.storage_objects
  where storage_account_id = p_storage_account_id
    and object_key = p_object_key
  for update;

  if not found then
    insert into public.storage_objects (
      storage_account_id, video_id, object_key, object_kind,
      size_bytes, content_type, status, last_verified_at
    )
    values (
      p_storage_account_id, p_video_id, p_object_key, p_object_kind,
      p_size_bytes, p_content_type, 'present', now()
    );
  else
    update public.storage_objects
    set video_id = coalesce(p_video_id, video_id),
        object_kind = p_object_kind,
        size_bytes = p_size_bytes,
        content_type = coalesce(p_content_type, content_type),
        status = 'present',
        last_verified_at = now(),
        updated_at = now()
    where storage_account_id = p_storage_account_id
      and object_key = p_object_key;
  end if;

  update public.storage_accounts
  set used_bytes = greatest(
        0,
        used_bytes + p_size_bytes
          - case when v_old_present then v_old_size else 0 end
      ),
      updated_at = now()
  where id = p_storage_account_id;
end;
$$;

create or replace function public.mark_b2_storage_objects_deleted(
  p_storage_account_id uuid,
  p_object_keys text[]
)
returns void
language plpgsql
security invoker
set search_path = ''
as $$
declare
  v_removed_bytes bigint := 0;
begin
  if p_object_keys is null or cardinality(p_object_keys) = 0 then
    return;
  end if;

  perform 1 from public.storage_accounts
  where id = p_storage_account_id
  for update;
  if not found then
    raise exception 'storage_account_not_found';
  end if;

  with changed as (
    update public.storage_objects
    set status = 'deleted', updated_at = now()
    where storage_account_id = p_storage_account_id
      and object_key = any(p_object_keys)
      and status in ('present','pending_delete')
    returning size_bytes
  )
  select coalesce(sum(size_bytes), 0) into v_removed_bytes from changed;

  update public.storage_accounts
  set used_bytes = greatest(0, used_bytes - v_removed_bytes),
      updated_at = now()
  where id = p_storage_account_id;
end;
$$;

create or replace function public.reconcile_b2_storage_usage(
  p_storage_account_id uuid,
  p_actual_bytes bigint
)
returns void
language plpgsql
security invoker
set search_path = ''
as $$
begin
  if p_actual_bytes is null or p_actual_bytes < 0 then
    raise exception 'invalid_reconciled_storage_usage';
  end if;

  update public.storage_accounts
  set used_bytes = p_actual_bytes,
      usage_reconciled_at = now(),
      updated_at = now()
  where id = p_storage_account_id;

  if not found then
    raise exception 'storage_account_not_found';
  end if;
end;
$$;

create or replace function public.expire_b2_storage_reservations()
returns integer
language plpgsql
security invoker
set search_path = ''
as $$
declare
  v_count integer := 0;
begin
  with expired as (
    update public.storage_reservations
    set status = 'expired', updated_at = now()
    where status = 'reserved' and expires_at <= now()
    returning storage_account_id, requested_bytes
  ),
  totals as (
    select storage_account_id, sum(requested_bytes) as bytes
    from expired
    group by storage_account_id
  )
  update public.storage_accounts a
  set reserved_bytes = greatest(0, a.reserved_bytes - totals.bytes),
      updated_at = now()
  from totals
  where a.id = totals.storage_account_id;

  get diagnostics v_count = row_count;
  return v_count;
end;
$$;

revoke all on function public.reserve_b2_storage(bigint, uuid, timestamptz) from public, anon, authenticated;
revoke all on function public.finalize_b2_storage_reservation(uuid, bigint, jsonb) from public, anon, authenticated;
revoke all on function public.release_b2_storage_reservation(uuid, boolean) from public, anon, authenticated;
revoke all on function public.record_b2_storage_object(uuid, text, text, bigint, text, uuid) from public, anon, authenticated;
revoke all on function public.mark_b2_storage_objects_deleted(uuid, text[]) from public, anon, authenticated;
revoke all on function public.reconcile_b2_storage_usage(uuid, bigint) from public, anon, authenticated;
revoke all on function public.expire_b2_storage_reservations() from public, anon, authenticated;

grant execute on function public.reserve_b2_storage(bigint, uuid, timestamptz) to service_role;
grant execute on function public.finalize_b2_storage_reservation(uuid, bigint, jsonb) to service_role;
grant execute on function public.release_b2_storage_reservation(uuid, boolean) to service_role;
grant execute on function public.record_b2_storage_object(uuid, text, text, bigint, text, uuid) to service_role;
grant execute on function public.mark_b2_storage_objects_deleted(uuid, text[]) to service_role;
grant execute on function public.reconcile_b2_storage_usage(uuid, bigint) to service_role;
grant execute on function public.expire_b2_storage_reservations() to service_role;
),
  provider_authorized boolean not null default false,
  is_primary boolean not null default false,
  enabled boolean not null default false,
  allocation_enabled boolean not null default false,
  health_status text not null default 'unconfigured'
    check (health_status in ('unconfigured','healthy','degraded','unavailable','disabled')),
  allocation_limit_bytes bigint
    check (allocation_limit_bytes is null or allocation_limit_bytes > 0),
  used_bytes bigint not null default 0 check (used_bytes >= 0),
  reserved_bytes bigint not null default 0 check (reserved_bytes >= 0),
  usage_reconciled_at timestamptz,
  last_selected_at timestamptz,
  last_health_check_at timestamptz,
  last_health_error text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  check (not allocation_enabled or enabled),
  check (not is_primary or enabled)
);

create unique index if not exists storage_accounts_one_primary_idx
  on public.storage_accounts (is_primary) where is_primary;

insert into public.storage_accounts (
  id, account_code, display_name, credential_prefix,
  is_primary, enabled, allocation_enabled, health_status
)
values (
  '00000000-0000-0000-0000-000000000001',
  'b2_primary',
  'Primary Backblaze B2',
  'B2',
  true,
  true,
  true,
  'healthy'
)
on conflict (account_code) do nothing;

create table if not exists public.storage_reservations (
  id uuid primary key default gen_random_uuid(),
  storage_account_id uuid not null references public.storage_accounts(id),
  video_id uuid,
  requested_bytes bigint not null check (requested_bytes > 0),
  actual_bytes bigint check (actual_bytes is null or actual_bytes >= 0),
  status text not null default 'reserved'
    check (status in ('reserved','committed','released','expired')),
  expires_at timestamptz not null,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists storage_reservations_expiry_idx
  on public.storage_reservations (expires_at)
  where status = 'reserved';

create index if not exists storage_reservations_account_idx
  on public.storage_reservations (storage_account_id, status);

create table if not exists public.storage_objects (
  id uuid primary key default gen_random_uuid(),
  storage_account_id uuid not null references public.storage_accounts(id),
  video_id uuid references public.videos(id) on delete set null,
  object_key text not null,
  object_kind text not null
    check (object_kind in (
      'video_source','video_playback','video_thumbnail','video_cover',
      'sound_audio','story_media','message_media','other'
    )),
  size_bytes bigint check (size_bytes is null or size_bytes >= 0),
  content_type text,
  status text not null default 'present'
    check (status in ('present','pending_delete','deleted','missing')),
  last_verified_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique (storage_account_id, object_key)
);

create index if not exists storage_objects_video_idx
  on public.storage_objects (video_id) where video_id is not null;
create index if not exists storage_objects_account_status_idx
  on public.storage_objects (storage_account_id, status);

alter table public.videos
  add column if not exists storage_account_id uuid,
  add column if not exists storage_reservation_id uuid
    references public.storage_reservations(id);

alter table public.sounds
  add column if not exists storage_account_id uuid;

update public.videos
set storage_account_id = '00000000-0000-0000-0000-000000000001'
where storage_account_id is null;

update public.sounds s
set storage_account_id = coalesce(
  (select v.storage_account_id from public.videos v where v.id = s.source_video_id),
  '00000000-0000-0000-0000-000000000001'::uuid
)
where s.storage_account_id is null;

alter table public.videos
  alter column storage_account_id set default '00000000-0000-0000-0000-000000000001',
  alter column storage_account_id set not null;
alter table public.sounds
  alter column storage_account_id set default '00000000-0000-0000-0000-000000000001',
  alter column storage_account_id set not null;

do $$
begin
  if not exists (
    select 1 from pg_constraint
    where conname = 'videos_storage_account_id_fkey'
      and conrelid = 'public.videos'::regclass
  ) then
    alter table public.videos
      add constraint videos_storage_account_id_fkey
      foreign key (storage_account_id) references public.storage_accounts(id);
  end if;
  if not exists (
    select 1 from pg_constraint
    where conname = 'sounds_storage_account_id_fkey'
      and conrelid = 'public.sounds'::regclass
  ) then
    alter table public.sounds
      add constraint sounds_storage_account_id_fkey
      foreign key (storage_account_id) references public.storage_accounts(id);
  end if;
end;
$$;

-- Preserve an inventory trail for existing objects. Unknown object sizes stay
-- NULL until a full bucket reconciliation measures them.
insert into public.storage_objects (
  storage_account_id, video_id, object_key, object_kind, size_bytes, status
)
select v.storage_account_id, v.id, v.storage_key, 'video_source',
       v.file_size_bytes, 'present'
from public.videos v
where nullif(v.storage_key, '') is not null
on conflict (storage_account_id, object_key) do nothing;

insert into public.storage_objects (
  storage_account_id, video_id, object_key, object_kind, size_bytes, status
)
select v.storage_account_id, v.id, v.playback_storage_key, 'video_playback',
       null, 'present'
from public.videos v
where nullif(v.playback_storage_key, '') is not null
on conflict (storage_account_id, object_key) do nothing;

insert into public.storage_objects (
  storage_account_id, video_id, object_key, object_kind, size_bytes, status
)
select v.storage_account_id, v.id, v.thumbnail_storage_key,
       case when v.thumbnail_storage_key like '%/custom-cover.jpg'
            then 'video_cover' else 'video_thumbnail' end,
       null, 'present'
from public.videos v
where nullif(v.thumbnail_storage_key, '') is not null
on conflict (storage_account_id, object_key) do nothing;

insert into public.storage_objects (
  storage_account_id, video_id, object_key, object_kind, size_bytes, status
)
select s.storage_account_id, s.source_video_id, s.audio_storage_key,
       'sound_audio', null, 'present'
from public.sounds s
where nullif(s.audio_storage_key, '') is not null
on conflict (storage_account_id, object_key) do nothing;

update public.storage_accounts a
set used_bytes = coalesce((
  select sum(o.size_bytes)
  from public.storage_objects o
  where o.storage_account_id = a.id
    and o.status = 'present'
    and o.size_bytes is not null
), 0),
updated_at = now()
where a.is_primary = true;

alter table public.storage_accounts enable row level security;
alter table public.storage_reservations enable row level security;
alter table public.storage_objects enable row level security;

revoke all on public.storage_accounts from anon, authenticated;
revoke all on public.storage_reservations from anon, authenticated;
revoke all on public.storage_objects from anon, authenticated;
grant select, insert, update, delete on public.storage_accounts to service_role;
grant select, insert, update, delete on public.storage_reservations to service_role;
grant select, insert, update, delete on public.storage_objects to service_role;

create or replace function public.reserve_b2_storage(
  p_requested_bytes bigint,
  p_video_id uuid default null,
  p_expires_at timestamptz default (now() + interval '10 minutes')
)
returns table (
  reservation_id uuid,
  storage_account_id uuid,
  account_code text,
  endpoint text,
  region text,
  bucket text,
  credential_prefix text
)
language plpgsql
security invoker
set search_path = ''
as $$
declare
  v_active_count integer;
  v_unconfigured_count integer;
  v_account public.storage_accounts%rowtype;
  v_reservation_id uuid;
begin
  if p_requested_bytes is null or p_requested_bytes <= 0 then
    raise exception 'invalid_storage_reservation_size';
  end if;
  if p_expires_at is null or p_expires_at <= now() then
    raise exception 'invalid_storage_reservation_expiry';
  end if;

  -- Serialize allocation decisions so concurrent uploads cannot over-reserve.
  perform pg_advisory_xact_lock(771234567890123::bigint);

  select count(*)::integer,
         count(*) filter (
           where allocation_limit_bytes is null
              or usage_reconciled_at is null
         )::integer
  into v_active_count, v_unconfigured_count
  from public.storage_accounts
  where enabled = true
    and allocation_enabled = true
    and health_status = 'healthy';

  if v_active_count = 0 then
    raise exception 'no_healthy_storage_accounts';
  end if;

  if v_active_count > 1 and v_unconfigured_count > 0 then
    raise exception 'storage_capacity_configuration_required';
  end if;

  select a.*
  into v_account
  from public.storage_accounts a
  where a.enabled = true
    and a.allocation_enabled = true
    and a.health_status = 'healthy'
    and (
      (v_active_count = 1 and a.allocation_limit_bytes is null)
      or (
        a.allocation_limit_bytes is not null
        and a.usage_reconciled_at is not null
        and a.used_bytes + a.reserved_bytes + p_requested_bytes
            <= a.allocation_limit_bytes
      )
    )
  order by
    case when a.allocation_limit_bytes is null then 0
         else (a.used_bytes + a.reserved_bytes)::numeric
              / a.allocation_limit_bytes::numeric
    end asc,
    a.last_selected_at asc nulls first,
    a.created_at asc,
    a.id asc
  limit 1
  for update;

  if not found then
    raise exception 'no_storage_capacity_available';
  end if;

  insert into public.storage_reservations (
    storage_account_id, video_id, requested_bytes, expires_at
  )
  values (
    v_account.id, p_video_id, p_requested_bytes, p_expires_at
  )
  returning id into v_reservation_id;

  update public.storage_accounts
  set reserved_bytes = reserved_bytes + p_requested_bytes,
      last_selected_at = now(),
      updated_at = now()
  where id = v_account.id;

  return query
  select v_reservation_id, v_account.id, v_account.account_code,
         v_account.endpoint, v_account.region, v_account.bucket,
         v_account.credential_prefix;
end;
$$;

create or replace function public.finalize_b2_storage_reservation(
  p_reservation_id uuid,
  p_actual_bytes bigint,
  p_objects jsonb
)
returns void
language plpgsql
security invoker
set search_path = ''
as $$
declare
  v_reservation public.storage_reservations%rowtype;
  v_object jsonb;
begin
  if p_actual_bytes is null or p_actual_bytes < 0
     or jsonb_typeof(coalesce(p_objects, '[]'::jsonb)) <> 'array' then
    raise exception 'invalid_storage_reservation_completion';
  end if;

  select * into v_reservation
  from public.storage_reservations
  where id = p_reservation_id
  for update;

  if not found then
    raise exception 'storage_reservation_not_found';
  end if;
  if v_reservation.status = 'committed' then
    return;
  end if;
  if v_reservation.status <> 'reserved' then
    raise exception 'storage_reservation_not_active';
  end if;
  if p_actual_bytes > v_reservation.requested_bytes then
    raise exception 'storage_reservation_size_exceeded';
  end if;

  update public.storage_accounts
  set reserved_bytes = greatest(0, reserved_bytes - v_reservation.requested_bytes),
      used_bytes = used_bytes + p_actual_bytes,
      updated_at = now()
  where id = v_reservation.storage_account_id;

  update public.storage_reservations
  set status = 'committed',
      actual_bytes = p_actual_bytes,
      updated_at = now()
  where id = p_reservation_id;

  for v_object in select value from jsonb_array_elements(coalesce(p_objects, '[]'::jsonb))
  loop
    insert into public.storage_objects (
      storage_account_id, video_id, object_key, object_kind,
      size_bytes, content_type, status, last_verified_at
    )
    values (
      v_reservation.storage_account_id,
      v_reservation.video_id,
      v_object ->> 'object_key',
      v_object ->> 'object_kind',
      nullif(v_object ->> 'size_bytes', '')::bigint,
      nullif(v_object ->> 'content_type', ''),
      'present',
      now()
    )
    on conflict (storage_account_id, object_key) do update
      set video_id = excluded.video_id,
          object_kind = excluded.object_kind,
          size_bytes = excluded.size_bytes,
          content_type = excluded.content_type,
          status = 'present',
          last_verified_at = now(),
          updated_at = now();
  end loop;
end;
$$;

create or replace function public.release_b2_storage_reservation(
  p_reservation_id uuid,
  p_expired boolean default false
)
returns void
language plpgsql
security invoker
set search_path = ''
as $$
declare
  v_reservation public.storage_reservations%rowtype;
begin
  select * into v_reservation
  from public.storage_reservations
  where id = p_reservation_id
  for update;

  if not found or v_reservation.status <> 'reserved' then
    return;
  end if;

  update public.storage_accounts
  set reserved_bytes = greatest(0, reserved_bytes - v_reservation.requested_bytes),
      updated_at = now()
  where id = v_reservation.storage_account_id;

  update public.storage_reservations
  set status = case when p_expired then 'expired' else 'released' end,
      updated_at = now()
  where id = p_reservation_id;
end;
$$;

create or replace function public.record_b2_storage_object(
  p_storage_account_id uuid,
  p_object_key text,
  p_object_kind text,
  p_size_bytes bigint,
  p_content_type text default null,
  p_video_id uuid default null
)
returns void
language plpgsql
security invoker
set search_path = ''
as $$
declare
  v_old_size bigint := 0;
  v_old_present boolean := false;
begin
  if p_object_key is null or length(p_object_key) = 0
     or p_size_bytes is null or p_size_bytes < 0 then
    raise exception 'invalid_storage_object';
  end if;

  perform 1 from public.storage_accounts
  where id = p_storage_account_id
  for update;
  if not found then
    raise exception 'storage_account_not_found';
  end if;

  select coalesce(size_bytes, 0), status = 'present'
  into v_old_size, v_old_present
  from public.storage_objects
  where storage_account_id = p_storage_account_id
    and object_key = p_object_key
  for update;

  if not found then
    insert into public.storage_objects (
      storage_account_id, video_id, object_key, object_kind,
      size_bytes, content_type, status, last_verified_at
    )
    values (
      p_storage_account_id, p_video_id, p_object_key, p_object_kind,
      p_size_bytes, p_content_type, 'present', now()
    );
  else
    update public.storage_objects
    set video_id = coalesce(p_video_id, video_id),
        object_kind = p_object_kind,
        size_bytes = p_size_bytes,
        content_type = coalesce(p_content_type, content_type),
        status = 'present',
        last_verified_at = now(),
        updated_at = now()
    where storage_account_id = p_storage_account_id
      and object_key = p_object_key;
  end if;

  update public.storage_accounts
  set used_bytes = greatest(
        0,
        used_bytes + p_size_bytes
          - case when v_old_present then v_old_size else 0 end
      ),
      updated_at = now()
  where id = p_storage_account_id;
end;
$$;

create or replace function public.mark_b2_storage_objects_deleted(
  p_storage_account_id uuid,
  p_object_keys text[]
)
returns void
language plpgsql
security invoker
set search_path = ''
as $$
declare
  v_removed_bytes bigint := 0;
begin
  if p_object_keys is null or cardinality(p_object_keys) = 0 then
    return;
  end if;

  perform 1 from public.storage_accounts
  where id = p_storage_account_id
  for update;
  if not found then
    raise exception 'storage_account_not_found';
  end if;

  with changed as (
    update public.storage_objects
    set status = 'deleted', updated_at = now()
    where storage_account_id = p_storage_account_id
      and object_key = any(p_object_keys)
      and status in ('present','pending_delete')
    returning size_bytes
  )
  select coalesce(sum(size_bytes), 0) into v_removed_bytes from changed;

  update public.storage_accounts
  set used_bytes = greatest(0, used_bytes - v_removed_bytes),
      updated_at = now()
  where id = p_storage_account_id;
end;
$$;

create or replace function public.reconcile_b2_storage_usage(
  p_storage_account_id uuid,
  p_actual_bytes bigint
)
returns void
language plpgsql
security invoker
set search_path = ''
as $$
begin
  if p_actual_bytes is null or p_actual_bytes < 0 then
    raise exception 'invalid_reconciled_storage_usage';
  end if;

  update public.storage_accounts
  set used_bytes = p_actual_bytes,
      usage_reconciled_at = now(),
      updated_at = now()
  where id = p_storage_account_id;

  if not found then
    raise exception 'storage_account_not_found';
  end if;
end;
$$;

create or replace function public.expire_b2_storage_reservations()
returns integer
language plpgsql
security invoker
set search_path = ''
as $$
declare
  v_count integer := 0;
begin
  with expired as (
    update public.storage_reservations
    set status = 'expired', updated_at = now()
    where status = 'reserved' and expires_at <= now()
    returning storage_account_id, requested_bytes
  ),
  totals as (
    select storage_account_id, sum(requested_bytes) as bytes
    from expired
    group by storage_account_id
  )
  update public.storage_accounts a
  set reserved_bytes = greatest(0, a.reserved_bytes - totals.bytes),
      updated_at = now()
  from totals
  where a.id = totals.storage_account_id;

  get diagnostics v_count = row_count;
  return v_count;
end;
$$;

revoke all on function public.reserve_b2_storage(bigint, uuid, timestamptz) from public, anon, authenticated;
revoke all on function public.finalize_b2_storage_reservation(uuid, bigint, jsonb) from public, anon, authenticated;
revoke all on function public.release_b2_storage_reservation(uuid, boolean) from public, anon, authenticated;
revoke all on function public.record_b2_storage_object(uuid, text, text, bigint, text, uuid) from public, anon, authenticated;
revoke all on function public.mark_b2_storage_objects_deleted(uuid, text[]) from public, anon, authenticated;
revoke all on function public.reconcile_b2_storage_usage(uuid, bigint) from public, anon, authenticated;
revoke all on function public.expire_b2_storage_reservations() from public, anon, authenticated;

grant execute on function public.reserve_b2_storage(bigint, uuid, timestamptz) to service_role;
grant execute on function public.finalize_b2_storage_reservation(uuid, bigint, jsonb) to service_role;
grant execute on function public.release_b2_storage_reservation(uuid, boolean) to service_role;
grant execute on function public.record_b2_storage_object(uuid, text, text, bigint, text, uuid) to service_role;
grant execute on function public.mark_b2_storage_objects_deleted(uuid, text[]) to service_role;
grant execute on function public.reconcile_b2_storage_usage(uuid, bigint) to service_role;
grant execute on function public.expire_b2_storage_reservations() to service_role;
