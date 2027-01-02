-- Keep output reservations large enough for every generated media file.
-- If actual output exceeds the estimate, increase the reservation atomically
-- before committing the measured storage usage.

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

  if v_active_count = 0 then
    raise exception 'no_healthy_storage_accounts';
  end if;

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

create or replace function public.finalize_b2_storage_reservation(
  p_reservation_id uuid,
  p_actual_bytes bigint,
  p_objects jsonb
)
returns void
language plpgsql
security invoker
set search_path = ''
as $function$
declare
  v_reservation public.storage_reservations%rowtype;
  v_object jsonb;
begin
  if p_reservation_id is null or p_actual_bytes is null or p_actual_bytes < 0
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
    -- Safe retry: inventory writes are idempotent and usage is not charged twice.
    for v_object in
      select value from jsonb_array_elements(coalesce(p_objects, '[]'::jsonb))
    loop
      perform public.record_b2_storage_object(
        v_reservation.storage_account_id,
        v_object ->> 'object_key',
        v_object ->> 'object_kind',
        nullif(v_object ->> 'size_bytes', '')::bigint,
        nullif(v_object ->> 'content_type', ''),
        v_reservation.video_id
      );
    end loop;
    return;
  end if;

  if v_reservation.status <> 'reserved' then
    raise exception 'storage_reservation_not_active';
  end if;

  -- The measured output wins over the estimate. Top up under the same
  -- transaction and capacity lock before converting reserved bytes to used.
  if p_actual_bytes > v_reservation.requested_bytes then
    perform public.top_up_b2_storage_reservation(
      p_reservation_id,
      p_actual_bytes - v_reservation.requested_bytes
    );

    select * into v_reservation
    from public.storage_reservations
    where id = p_reservation_id
    for update;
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

  for v_object in
    select value from jsonb_array_elements(coalesce(p_objects, '[]'::jsonb))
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
$function$;

revoke all on function public.finalize_b2_storage_reservation(uuid, bigint, jsonb)
  from public, anon, authenticated;
grant execute on function public.finalize_b2_storage_reservation(uuid, bigint, jsonb)
  to service_role;

comment on function public.finalize_b2_storage_reservation(uuid, bigint, jsonb)
is 'Atomically tops up underestimated reservations, records actual object usage, and clears reserved capacity exactly once.';
