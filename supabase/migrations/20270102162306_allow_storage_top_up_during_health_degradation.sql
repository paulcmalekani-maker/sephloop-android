-- An existing reservation belongs to a known account. A temporary loss of
-- account health must not block committing bytes already stored in that account.
-- Capacity is still enforced whenever that account has a configured limit.

create or replace function public.top_up_b2_storage_reservation(
  p_reservation_id uuid,
  p_additional_bytes bigint
)
returns bigint
language plpgsql
security invoker
set search_path = ''
as $function$
declare
  v_reservation public.storage_reservations%rowtype;
  v_account public.storage_accounts%rowtype;
  v_active_count integer;
begin
  if p_reservation_id is null or p_additional_bytes is null or p_additional_bytes <= 0 then
    raise exception 'invalid_storage_reservation_top_up';
  end if;

  perform pg_advisory_xact_lock(771234567890123::bigint);

  select * into v_reservation
  from public.storage_reservations
  where id = p_reservation_id
  for update;

  if not found then
    raise exception 'storage_reservation_not_found';
  end if;
  if v_reservation.status <> 'reserved' then
    raise exception 'storage_reservation_not_active';
  end if;

  select * into v_account
  from public.storage_accounts
  where id = v_reservation.storage_account_id
  for update;

  if not found then
    raise exception 'storage_account_not_found';
  end if;

  select count(*)::integer into v_active_count
  from public.storage_accounts
  where enabled = true
    and allocation_enabled = true
    and provider_authorized = true
    and health_status = 'healthy'
    and reconciliation_in_progress = false;

  if v_active_count > 1 and
     (v_account.allocation_limit_bytes is null or v_account.usage_reconciled_at is null) then
    raise exception 'storage_capacity_configuration_required';
  end if;

  if v_account.allocation_limit_bytes is not null then
    if v_account.usage_reconciled_at is null then
      raise exception 'storage_capacity_configuration_required';
    end if;
    if v_account.used_bytes + v_account.reserved_bytes + p_additional_bytes
       > v_account.allocation_limit_bytes then
      raise exception 'no_storage_capacity_available';
    end if;
  end if;

  update public.storage_accounts
  set reserved_bytes = reserved_bytes + p_additional_bytes,
      updated_at = now()
  where id = v_reservation.storage_account_id;

  update public.storage_reservations
  set requested_bytes = requested_bytes + p_additional_bytes,
      updated_at = now()
  where id = p_reservation_id;

  return v_reservation.requested_bytes + p_additional_bytes;
end;
$function$;

revoke all on function public.top_up_b2_storage_reservation(uuid, bigint)
  from public, anon, authenticated;
grant execute on function public.top_up_b2_storage_reservation(uuid, bigint)
  to service_role;
