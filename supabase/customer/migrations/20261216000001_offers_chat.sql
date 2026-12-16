-- Offers: 10 seconds to accept. A worker "opens" an offer to see it; once 2 or more workers
-- have opened the same job, everyone's remaining time is cut to at most 5 seconds.
-- Missed (expired) offers are offered again on the next maintenance round.
-- Chat: only while the job is active (accepted .. working).

alter table public.job_offers add column if not exists viewed_at timestamptz;

create or replace function public.dispatch_job(p_job uuid) returns int
language plpgsql security definer set search_path = public as $$
declare
  j public.jobs;
  v_favs uuid[];
  v_exclude uuid[];
  v_found jsonb;
  v_count int := 0;
  v_open_at timestamptz;
begin
  select * into j from public.jobs where id = p_job for update;
  if not found or j.status <> 'searching' then return 0; end if;

  v_favs := array(select worker_id from public.favourites where customer_id = j.customer_id);
  if j.preferred_worker_id is not null then v_favs := v_favs || j.preferred_worker_id; end if;
  -- still deciding / said no on this job, or busy on another job (free plan: one active job at a time)
  v_exclude := array(select worker_id from public.job_offers where job_id = j.id
                       and status in ('pending', 'declined', 'accepted', 'taken'))
            || array(select worker_id from public.jobs where worker_id is not null
                       and status in ('accepted', 'en_route', 'arrived', 'working'));

  v_found := private.worker_rpc('bridge_nearby_workers', jsonb_build_object(
    'p_lat', j.lat, 'p_lng', j.lng, 'p_category', j.category_id, 'p_licence', j.requires_licence,
    'p_favourites', to_jsonb(v_favs), 'p_exclude', to_jsonb(v_exclude)));

  insert into public.job_offers (job_id, worker_id, priority, distance_km, visible_at, expires_at)
  select j.id, (x ->> 'worker_id')::uuid, coalesce((x ->> 'favourite')::boolean, false),
         (x ->> 'distance_km')::double precision, now(), now() + interval '10 seconds'
  from jsonb_array_elements(coalesce(v_found, '[]'::jsonb)) as x
  on conflict (job_id, worker_id) do update
     set status = 'pending', visible_at = now(), expires_at = now() + interval '10 seconds', viewed_at = null,
         distance_km = excluded.distance_km
   where public.job_offers.status = 'expired';
  get diagnostics v_count = row_count;

  -- Favourited / requested workers get the first 10 seconds alone.
  if exists (select 1 from public.job_offers where job_id = j.id and priority and status = 'pending')
     and now() < j.search_started_at + interval '10 seconds' then
    v_open_at := j.search_started_at + interval '10 seconds';
    update public.job_offers set visible_at = v_open_at, expires_at = v_open_at + interval '10 seconds'
     where job_id = j.id and not priority and status = 'pending' and visible_at < v_open_at;
  end if;
  return v_count;
end $$;

-- Worker opened the offer to look at it.
create or replace function public.view_offer(p_offer_id bigint) returns int
language plpgsql security definer set search_path = public as $$
declare
  o public.job_offers;
  v_viewers int;
begin
  select * into o from public.job_offers where id = p_offer_id and worker_id = public.require_worker() for update;
  if not found or o.status <> 'pending' then return 0; end if;
  update public.job_offers set viewed_at = coalesce(viewed_at, now()) where id = o.id;

  select count(*) into v_viewers from public.job_offers
   where job_id = o.job_id and status = 'pending' and viewed_at is not null;
  if v_viewers >= 2 then
    update public.job_offers set expires_at = least(expires_at, now() + interval '5 seconds')
     where job_id = o.job_id and status = 'pending';
  end if;
  return v_viewers;
end $$;

drop function if exists public.my_offers();
create function public.my_offers()
returns table (offer_id bigint, job_id uuid, priority boolean, returning_customer boolean,
               job_name text, category_id text, area_label text, approx_lat double precision,
               approx_lng double precision, distance_km double precision, offer_price numeric,
               min_price numeric, max_price numeric, note text, seconds_left int, viewers int, opened boolean)
language sql stable security definer set search_path = public as $$
  select o.id, o.job_id, o.priority,
         exists (select 1 from public.jobs pj where pj.customer_id = j.customer_id
                 and pj.worker_id = o.worker_id and pj.status = 'completed'),
         j.job_name, j.category_id, j.area_label,
         round(j.lat::numeric, 2)::double precision, round(j.lng::numeric, 2)::double precision,
         o.distance_km, j.offer_price, j.min_price, j.max_price, j.note,
         greatest(0, ceil(extract(epoch from (o.expires_at - now()))))::int,
         (select count(*) from public.job_offers v where v.job_id = o.job_id and v.status = 'pending' and v.viewed_at is not null)::int,
         o.viewed_at is not null
  from public.job_offers o
  join public.jobs j on j.id = o.job_id
  where o.worker_id = public.current_worker() and o.status = 'pending' and j.status = 'searching'
    and o.visible_at <= now() and o.expires_at > now()
  order by o.priority desc, o.created_at
$$;

-- Chat only while the job is in progress.
drop policy if exists messages_send on public.messages;
create policy messages_send on public.messages for insert to authenticated with check (
  sender_id = auth.uid() and exists (
    select 1 from public.jobs j where j.id = messages.job_id
      and ((j.customer_id = auth.uid() and public.is_customer_login()) or j.worker_id = public.current_worker())
      and j.status in ('accepted', 'en_route', 'arrived', 'working')
  )
);

revoke execute on function public.my_offers(), public.view_offer(bigint) from public, anon;
grant execute on function public.my_offers(), public.view_offer(bigint) to authenticated;
