-- Storage reconciliation no longer needs to wait for retired FFmpeg jobs.
create or replace function public.begin_b2_storage_reconciliation(p_storage_account_id uuid)
returns void
language plpgsql
set search_path to ''
as $function$
begin
  perform 1
  from public.storage_accounts
  where id = p_storage_account_id
  for update;

  if not found then
    raise exception 'storage_account_not_found';
  end if;

  if exists (
    select 1 from public.storage_reservations r
    where r.storage_account_id = p_storage_account_id
      and r.status = 'reserved'
  ) then
    raise exception 'storage_upload_reservations_pending';
  end if;

  if exists (
    select 1 from public.storage_objects o
    where o.storage_account_id = p_storage_account_id
      and o.status = 'pending_delete'
  ) then
    raise exception 'storage_deletions_pending';
  end if;

  update public.storage_accounts
  set usage_reconciled_at = null,
      reconciliation_in_progress = true,
      reconciliation_started_at = now(),
      updated_at = now()
  where id = p_storage_account_id;

  update public.storage_objects
  set last_verified_at = null
  where storage_account_id = p_storage_account_id;
end;
$function$;
