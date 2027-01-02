-- Add hashtag affinity to the existing For You ranking.
-- Interests are inferred from recent likes, bookmarks, comments and watch activity.
-- No new user profile data or client-side tracking is required.

create or replace function public.get_personalized_video_feed(
  p_limit integer default 10,
  p_cursor_score numeric default null,
  p_cursor_created_at timestamptz default null,
  p_cursor_id uuid default null
)
returns table(video_id uuid, recommendation_score numeric, video_created_at timestamptz)
language sql
stable
set search_path to ''
as $function$
  with viewer as (select auth.uid() as user_id),
  creator_signals as (
    select signals.creator_id, sum(signals.weight)::numeric as affinity
    from (
      select v.user_id as creator_id, 4.0::numeric as weight
      from public.video_likes l join public.videos v on v.id = l.video_id
      cross join viewer me
      where l.user_id = me.user_id and l.created_at >= now() - interval '60 days'
      union all
      select v.user_id, 5.0::numeric
      from public.bookmarks b join public.videos v on v.id = b.video_id
      cross join viewer me
      where b.user_id = me.user_id and b.created_at >= now() - interval '90 days'
      union all
      select v.user_id, 4.5::numeric
      from public.comments c join public.videos v on v.id = c.video_id
      cross join viewer me
      where c.user_id = me.user_id and not c.is_deleted
        and c.created_at >= now() - interval '60 days'
      union all
      select v.user_id,
        (1.0 + least(1.0, coalesce(vw.watched_seconds, 0) / greatest(v.duration_seconds, 1)))::numeric
      from public.video_views vw join public.videos v on v.id = vw.video_id
      cross join viewer me
      where vw.user_id = me.user_id and vw.created_at >= now() - interval '30 days'
    ) signals
    group by signals.creator_id
  ),
  hashtag_signals as (
    select signals.hashtag_id, sum(signals.weight)::numeric as affinity
    from (
      select vh.hashtag_id, 4.0::numeric as weight
      from public.video_likes l
      join public.video_hashtags vh on vh.video_id = l.video_id
      cross join viewer me
      where l.user_id = me.user_id and l.created_at >= now() - interval '60 days'
      union all
      select vh.hashtag_id, 5.0::numeric
      from public.bookmarks b
      join public.video_hashtags vh on vh.video_id = b.video_id
      cross join viewer me
      where b.user_id = me.user_id and b.created_at >= now() - interval '90 days'
      union all
      select vh.hashtag_id, 4.5::numeric
      from public.comments c
      join public.video_hashtags vh on vh.video_id = c.video_id
      cross join viewer me
      where c.user_id = me.user_id and not c.is_deleted
        and c.created_at >= now() - interval '60 days'
      union all
      select vh.hashtag_id,
        (1.0 + least(1.0, coalesce(vw.watched_seconds, 0) / greatest(v.duration_seconds, 1)))::numeric
      from public.video_views vw
      join public.video_hashtags vh on vh.video_id = vw.video_id
      join public.videos v on v.id = vw.video_id
      cross join viewer me
      where vw.user_id = me.user_id and vw.created_at >= now() - interval '30 days'
    ) signals
    group by signals.hashtag_id
  ),
  candidates as (
    select v.id, v.user_id, v.created_at,
      (
        coalesce(cs.affinity, 0) * 1.15
        + case when f.following_id is not null then 7.0 else 0 end
        + case when v.user_id = me.user_id then 12.0 else 0 end
        + case when p.country_code is not null and v.country_code = p.country_code then 1.25 else 0 end
        + case when p.preferred_language is not null and v.language_code = p.preferred_language then 1.75 else 0 end
        + coalesce((
            select sum(hs.affinity) * 0.8
            from public.video_hashtags candidate_tags
            join hashtag_signals hs on hs.hashtag_id = candidate_tags.hashtag_id
            where candidate_tags.video_id = v.id
          ), 0)
        + least(4.0, ln(1.0 + greatest(v.like_count, 0) * 2
                           + greatest(v.comment_count, 0) * 3
                           + greatest(v.share_count, 0) * 4))
        + greatest(0.0, 3.0 - extract(epoch from (now() - v.created_at)) / 86400.0 * 0.45)
        - case when recent.video_id is not null then 4.0 else 0 end
        + (mod(abs(hashtext(v.id::text)), 1000)::numeric / 10000.0)
      )::numeric as score
    from public.videos v
    cross join viewer me
    left join public.profiles p on p.id = me.user_id
    left join creator_signals cs on cs.creator_id = v.user_id
    left join public.follows f on f.follower_id = me.user_id and f.following_id = v.user_id
    left join lateral (
      select vw.video_id from public.video_views vw
      where vw.user_id = me.user_id and vw.video_id = v.id
        and vw.created_at >= now() - interval '3 days' limit 1
    ) recent on true
    where me.user_id is not null and v.status = 'published'
      and v.visibility = 'public'
  ),
  diversified as (
    select c.id, c.created_at,
      (c.score - ((row_number() over (
        partition by c.user_id order by c.score desc, c.created_at desc, c.id desc
      ) - 1) * 1.25))::numeric as final_score
    from candidates c
  )
  select d.id, d.final_score, d.created_at from diversified d
  where p_cursor_score is null
     or d.final_score < p_cursor_score
     or (d.final_score = p_cursor_score and d.created_at < p_cursor_created_at)
     or (d.final_score = p_cursor_score and d.created_at = p_cursor_created_at and d.id < p_cursor_id)
  order by d.final_score desc, d.created_at desc, d.id desc
  limit greatest(1, least(coalesce(p_limit, 10), 21));
$function$;
