create policy "live_streams deny direct client access"
on public.live_streams for all to anon, authenticated
using (false) with check (false);

create policy "live_stream_participants deny direct client access"
on public.live_stream_participants for all to anon, authenticated
using (false) with check (false);
