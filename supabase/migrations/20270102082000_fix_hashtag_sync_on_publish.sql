-- Rebuild hashtag links when a video changes from draft to published,
-- even when its caption itself has not changed.

create or replace function private.sync_video_hashtags()
returns trigger
language plpgsql
security definer
set search_path to ''
as $function$
declare
  item text;
  normalized text;
  tag_id uuid;
begin
  if tg_op = 'UPDATE' then
    if new.caption is not distinct from old.caption
       and new.status is not distinct from old.status then
      return new;
    end if;
    delete from public.video_hashtags where video_id = new.id;
  end if;

  if new.caption is null or new.status <> 'published' then
    return new;
  end if;

  for item in
    select distinct matches.match[1]
    from regexp_matches(new.caption, '#([[:alnum:]_]{1,50})', 'g') as matches(match)
  loop
    normalized := lower(item);
    insert into public.hashtags(tag)
    values (normalized)
    on conflict (lower(tag)) do nothing;

    select id into tag_id
    from public.hashtags
    where lower(tag) = normalized
    limit 1;

    if tag_id is not null then
      insert into public.video_hashtags(video_id, hashtag_id)
      values (new.id, tag_id)
      on conflict do nothing;
    end if;
  end loop;

  return new;
end;
$function$;
