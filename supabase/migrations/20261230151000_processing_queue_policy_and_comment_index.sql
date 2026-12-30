-- Keep the private queue inaccessible to app roles while making its
-- service-role-only access explicit to the RLS advisor.
create policy "Service role manages processing jobs"
on public.video_processing_jobs
for all
to service_role
using (true)
with check (true);

create index if not exists comments_parent_id_idx
on public.comments (parent_id)
where parent_id is not null;

create or replace function private.enqueue_video_processing_job()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if tg_op = 'INSERT' then
    if new.status = 'processing' and new.upload_completed_at is not null then
      insert into public.video_processing_jobs (video_id, status, attempts, claimed_at, last_error)
      values (new.id, 'pending', 0, null, null)
      on conflict (video_id) do update
        set status = 'pending',
            attempts = 0,
            claimed_at = null,
            last_error = null,
            updated_at = now();
    end if;
    return new;
  end if;

  if new.status = 'processing'
     and new.upload_completed_at is not null
     and (
       old.upload_completed_at is distinct from new.upload_completed_at
       or old.status is distinct from new.status
     )
  then
    insert into public.video_processing_jobs (video_id, status, attempts, claimed_at, last_error)
    values (new.id, 'pending', 0, null, null)
    on conflict (video_id) do update
      set status = 'pending',
          attempts = 0,
          claimed_at = null,
          last_error = null,
          updated_at = now();
  end if;
  return new;
end;
$$;

revoke all on function private.enqueue_video_processing_job() from public, anon, authenticated;
