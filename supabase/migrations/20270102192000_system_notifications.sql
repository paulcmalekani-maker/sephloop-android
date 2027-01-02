create table if not exists public.system_notifications (
  id uuid primary key default gen_random_uuid(),
  recipient_id uuid references public.profiles(id) on delete cascade,
  title text not null check (char_length(title) between 1 and 120),
  body text not null check (char_length(body) between 1 and 2000),
  category text not null default 'system' check (category in ('system','safety','maintenance','feature','policy')),
  action_uri text,
  published_by uuid references public.profiles(id) on delete set null,
  created_at timestamptz not null default now()
);

create index if not exists system_notifications_created_idx
  on public.system_notifications(created_at desc);
create index if not exists system_notifications_recipient_idx
  on public.system_notifications(recipient_id, created_at desc);

create table if not exists public.system_notification_reads (
  notification_id uuid not null references public.system_notifications(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  read_at timestamptz not null default now(),
  primary key (notification_id, user_id)
);

alter table public.system_notifications enable row level security;
alter table public.system_notification_reads enable row level security;
revoke all on public.system_notifications from anon, authenticated;
revoke all on public.system_notification_reads from anon, authenticated;
grant select on public.system_notifications to authenticated;
grant select, insert on public.system_notification_reads to authenticated;

drop policy if exists "Users read broadcasts and addressed system notices" on public.system_notifications;
create policy "Users read broadcasts and addressed system notices"
on public.system_notifications for select to authenticated
using (recipient_id is null or recipient_id = (select auth.uid()));

drop policy if exists "Users read their own system notice receipts" on public.system_notification_reads;
create policy "Users read their own system notice receipts"
on public.system_notification_reads for select to authenticated
using (user_id = (select auth.uid()));

drop policy if exists "Users acknowledge visible system notices" on public.system_notification_reads;
create policy "Users acknowledge visible system notices"
on public.system_notification_reads for insert to authenticated
with check (
  user_id = (select auth.uid())
  and exists (
    select 1 from public.system_notifications n
    where n.id = notification_id
      and (n.recipient_id is null or n.recipient_id = (select auth.uid()))
  )
);
