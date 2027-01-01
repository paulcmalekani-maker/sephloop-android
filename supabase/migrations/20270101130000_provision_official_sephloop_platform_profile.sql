-- Provision SephLoop's official public platform profile without a developer signup.
-- The Auth identity has no password and is permanently banned from interactive login.
-- Publishing will be performed later through a separately authorised server-side admin path.

begin;

create table if not exists private.platform_accounts (
  profile_id uuid primary key references public.profiles(id) on delete restrict,
  account_key text not null unique,
  created_at timestamptz not null default now(),
  constraint platform_accounts_key_format check (account_key ~ '^[a-z0-9_]{3,30}$')
);

revoke all on table private.platform_accounts from anon, authenticated;

create or replace function private.guard_platform_profile()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if tg_op = 'DELETE' then
    if exists (
      select 1 from private.platform_accounts a where a.profile_id = old.id
    ) then
      raise exception 'The official SephLoop profile cannot be deleted';
    end if;
    return old;
  end if;

  if new.username = 'sephloop'
     and not exists (
       select 1 from private.platform_accounts a where a.profile_id = new.id
     ) then
    raise exception 'The username sephloop is reserved for the official platform account';
  end if;

  if exists (
    select 1 from private.platform_accounts a where a.profile_id = old.id
  ) and new.username <> old.username then
    raise exception 'The official SephLoop username is reserved and cannot be changed';
  end if;

  return new;
end;
$$;

drop trigger if exists guard_platform_profile on public.profiles;
create trigger guard_platform_profile
before update or delete on public.profiles
for each row execute function private.guard_platform_profile();

do $$
declare
  platform_user_id uuid;
begin
  select p.id into platform_user_id
  from public.profiles p
  join private.platform_accounts a on a.profile_id = p.id
  where a.account_key = 'sephloop';

  if platform_user_id is null then
    platform_user_id := gen_random_uuid();

    insert into auth.users (
      id, aud, role, email, encrypted_password,
      email_confirmed_at, raw_app_meta_data, raw_user_meta_data,
      banned_until, created_at, updated_at, is_anonymous
    ) values (
      platform_user_id,
      'authenticated',
      'authenticated',
      'platform-sephloop@accounts.sephloop.invalid',
      null,
      now(),
      '{"provider":"system","providers":["system"],"platform_account":true}'::jsonb,
      '{"username":"sephloop","display_name":"SephLoop"}'::jsonb,
      'infinity'::timestamptz,
      now(),
      now(),
      false
    );

    insert into private.platform_accounts (profile_id, account_key)
    values (platform_user_id, 'sephloop');
  end if;

  update public.profiles
  set username = 'sephloop',
      display_name = 'SephLoop',
      bio = 'Discover amazing videos, creators and stories. Welcome to SephLoop.',
      is_private = false,
      country_code = 'ZM',
      updated_at = now()
  where id = platform_user_id;
end;
$$;

commit;
