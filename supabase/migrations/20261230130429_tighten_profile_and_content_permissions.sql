
drop policy "Profiles are publicly readable" on public.profiles;
create policy "Public profiles and approved private profiles are visible" on public.profiles
for select to anon, authenticated using (
  is_private = false
  or id = (select auth.uid())
  or exists (
    select 1 from public.follows f
    where f.follower_id = (select auth.uid()) and f.following_id = profiles.id
  )
);

revoke update on public.videos from authenticated;
grant update (caption, visibility, thumbnail_key, language_code) on public.videos to authenticated;

revoke update on public.comments from authenticated;
grant update (body, is_deleted) on public.comments to authenticated;
