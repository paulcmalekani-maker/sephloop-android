-- Use the same global allocation lock order as reserve and top-up operations.
-- This prevents lock-order deadlocks when duplicate completion requests race.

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

  -- All reservation-changing functions acquire this lock before row locks.
  perform pg_advisory_xact_lock(771234567890123::bigint);

  select * into v_reservation
  from public.storage_reservations
  where id = p_reservation_id
  for update;

  if not found then
    raise exception 'storage_reservation_not_found';
  end if;

  if v_reservation.status = 'committed' then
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
