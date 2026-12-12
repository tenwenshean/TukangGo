-- TukangGo server logic. Apps change jobs only through these functions,
-- so nobody can skip a step (e.g. complete a job without photo proof).

-- ---------- helpers ----------

create or replace function public.distance_km(lat1 double precision, lng1 double precision,
                                              lat2 double precision, lng2 double precision)
returns double precision language sql immutable as $$
  select 2 * 6371 * asin(least(1, sqrt(
    power(sin(radians(lat2 - lat1) / 2), 2) +
    cos(radians(lat1)) * cos(radians(lat2)) * power(sin(radians(lng2 - lng1) / 2), 2)
  )))
$$;

create or replace function public.rm(p numeric) returns text language sql immutable as $$
  select 'RM ' || case when p = trunc(p) then trunc(p)::text else to_char(p, 'FM999999990.00') end
$$;

create or replace function public.is_admin() returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from public.profiles where id = auth.uid() and role = 'admin' and not suspended)
$$;

create or replace function public.has_role(r public.user_role) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from public.profiles where id = auth.uid() and role = r and not suspended)
$$;

create or replace function public.first_name(p_user uuid) returns text
language sql stable security definer set search_path = public as $$
  select coalesce(nullif(split_part(trim(full_name), ' ', 1), ''), 'Someone') from public.profiles where id = p_user
$$;

create or replace function public.notify_user(p_user uuid, p_kind text, p_title text, p_body text, p_job uuid default null)
returns void language sql security definer set search_path = public as $$
  insert into public.notifications (user_id, kind, title, body, job_id)
  values (p_user, p_kind, p_title, coalesce(p_body, ''), p_job)
$$;

-- ---------- sign-up ----------

create or replace function public.handle_new_user() returns trigger
language plpgsql security definer set search_path = public as $$
declare
  v_role public.user_role;
  v_cats text[];
begin
  -- Only customer or worker can be chosen at sign-up. Admins are promoted by hand.
  v_role := case new.raw_user_meta_data ->> 'role' when 'worker' then 'worker'::public.user_role
                                                    else 'customer'::public.user_role end;
  insert into public.profiles (id, role, full_name, phone)
  values (new.id, v_role, coalesce(new.raw_user_meta_data ->> 'full_name', ''), new.raw_user_meta_data ->> 'phone');

  if v_role = 'worker' then
    select coalesce(array_agg(x), '{}') into v_cats
    from jsonb_array_elements_text(coalesce(new.raw_user_meta_data -> 'categories', '[]'::jsonb)) as x
    where x in (select id from public.service_categories);
    insert into public.workers (id, categories) values (new.id, v_cats);
  end if;
  return new;
end $$;

create trigger on_auth_user_created
  after insert on auth.users
  for each row execute function public.handle_new_user();

create or replace function public.update_my_profile(p_full_name text, p_phone text)
returns void language plpgsql security definer set search_path = public as $$
begin
  update public.profiles set full_name = coalesce(trim(p_full_name), full_name), phone = p_phone
  where id = auth.uid();
end $$;

-- ---------- matching ----------

-- Sends offers for a searching job. Favourited (or specifically requested) workers
-- get the job alone for the first 15 seconds, then everyone nearby sees it.
create or replace function public.dispatch_job(p_job uuid) returns int
language plpgsql security definer set search_path = public as $$
declare
  j public.jobs;
  v_count int := 0;
  v_open_at timestamptz;
begin
  select * into j from public.jobs where id = p_job for update;
  if not found or j.status <> 'searching' then return 0; end if;

  insert into public.job_offers (job_id, worker_id, priority, distance_km, visible_at, expires_at)
  select j.id, c.id, c.fav, round(c.d::numeric, 1)::double precision, now(), now() + interval '45 seconds'
  from (
    select w.id,
           public.distance_km(j.lat, j.lng, l.lat, l.lng) as d,
           (coalesce(w.id = j.preferred_worker_id, false)
             or exists (select 1 from public.favourites f
                        where f.customer_id = j.customer_id and f.worker_id = w.id)) as fav
    from public.workers w
    join public.worker_locations l on l.worker_id = w.id
    join public.profiles p on p.id = w.id
    where w.online
      and not p.suspended
      and w.id <> j.customer_id
      and j.category_id = any (w.categories)
      and (j.requires_licence is null or j.requires_licence = any (w.licences))
      and l.updated_at > now() - interval '15 minutes'
      and not exists (select 1 from public.job_offers o where o.job_id = j.id and o.worker_id = w.id)
      -- free plan: one active job at a time
      and not exists (select 1 from public.jobs a where a.worker_id = w.id
                      and a.status in ('accepted', 'en_route', 'arrived', 'working'))
  ) c
  where c.d <= 20 or c.fav
  order by c.fav desc, c.d asc
  limit 10;
  get diagnostics v_count = row_count;

  -- Hold back normal offers until the favourite head start is over.
  if exists (select 1 from public.job_offers where job_id = j.id and priority) then
    v_open_at := j.search_started_at + interval '15 seconds';
    update public.job_offers
       set visible_at = v_open_at,
           expires_at = v_open_at + interval '45 seconds'
     where job_id = j.id and not priority and status = 'pending' and visible_at < v_open_at;
  end if;
  return v_count;
end $$;

create or replace function public.request_job(
  p_job_type_id int, p_offer_price numeric, p_note text, p_address_full text, p_area_label text,
  p_lat double precision, p_lng double precision, p_preferred_worker_id uuid default null)
returns public.jobs language plpgsql security definer set search_path = public as $$
declare
  t public.job_types;
  j public.jobs;
begin
  if not public.has_role('customer') then raise exception 'Only customer accounts can book jobs'; end if;
  select * into t from public.job_types where id = p_job_type_id and active;
  if not found then raise exception 'Unknown job type'; end if;
  if p_offer_price is null or p_offer_price < t.min_price or p_offer_price > t.max_price then
    raise exception 'Your offer must be between % and %', public.rm(t.min_price), public.rm(t.max_price);
  end if;
  if coalesce(trim(p_address_full), '') = '' then raise exception 'Please enter the service address'; end if;
  if (select count(*) from public.jobs where customer_id = auth.uid()
      and status in ('searching', 'accepted', 'en_route', 'arrived', 'working')) >= 3 then
    raise exception 'You already have 3 active jobs';
  end if;

  insert into public.jobs (customer_id, job_type_id, job_name, category_id, requires_licence,
                           min_price, max_price, offer_price, note, address_full, area_label,
                           lat, lng, preferred_worker_id)
  values (auth.uid(), t.id, t.name, t.category_id, t.requires_licence, t.min_price, t.max_price,
          p_offer_price, nullif(trim(p_note), ''), trim(p_address_full),
          coalesce(nullif(trim(p_area_label), ''), 'Nearby'), p_lat, p_lng, p_preferred_worker_id)
  returning * into j;

  insert into public.job_tracking (job_id) values (j.id);
  perform public.dispatch_job(j.id);
  return j;
end $$;

-- Offers for the signed-in worker: brief location only (area + rounded coordinates).
create or replace function public.my_offers()
returns table (offer_id bigint, job_id uuid, priority boolean, returning_customer boolean,
               job_name text, category_id text, area_label text, approx_lat double precision,
               approx_lng double precision, distance_km double precision, offer_price numeric,
               min_price numeric, max_price numeric, note text, seconds_left int)
language sql stable security definer set search_path = public as $$
  select o.id, o.job_id, o.priority,
         exists (select 1 from public.jobs pj where pj.customer_id = j.customer_id
                 and pj.worker_id = o.worker_id and pj.status = 'completed'),
         j.job_name, j.category_id, j.area_label,
         round(j.lat::numeric, 2)::double precision, round(j.lng::numeric, 2)::double precision,
         o.distance_km, j.offer_price, j.min_price, j.max_price, j.note,
         greatest(0, extract(epoch from (o.expires_at - now())))::int
  from public.job_offers o
  join public.jobs j on j.id = o.job_id
  where o.worker_id = auth.uid() and o.status = 'pending' and j.status = 'searching'
    and o.visible_at <= now() and o.expires_at > now()
  order by o.priority desc, o.created_at
$$;

create or replace function public.accept_offer(p_offer_id bigint) returns uuid
language plpgsql security definer set search_path = public as $$
declare
  o public.job_offers;
  j public.jobs;
begin
  select * into o from public.job_offers where id = p_offer_id and worker_id = auth.uid() for update;
  if not found then raise exception 'Offer not found'; end if;
  if o.status <> 'pending' or o.expires_at <= now() then raise exception 'This offer has expired'; end if;
  if o.visible_at > now() then raise exception 'This offer is not open yet'; end if;
  if exists (select 1 from public.profiles where id = auth.uid() and suspended) then
    raise exception 'Your account is suspended';
  end if;
  if exists (select 1 from public.jobs where worker_id = auth.uid()
             and status in ('accepted', 'en_route', 'arrived', 'working')) then
    raise exception 'Finish your current job first';
  end if;

  update public.jobs set worker_id = auth.uid(), status = 'accepted', accepted_at = now()
   where id = o.job_id and status = 'searching'
  returning * into j;
  if not found then raise exception 'Another worker already took this job'; end if;

  update public.job_offers
     set status = case when id = o.id then 'accepted'::public.offer_status else 'taken'::public.offer_status end
   where job_id = j.id and status = 'pending';

  perform public.notify_user(j.customer_id, 'job_accepted',
    public.first_name(auth.uid()) || ' accepted your job',
    j.job_name || ' · ' || public.rm(j.offer_price) || '. You can track them live now.', j.id);
  return j.id;
end $$;

create or replace function public.decline_offer(p_offer_id bigint) returns void
language sql security definer set search_path = public as $$
  update public.job_offers set status = 'declined'
  where id = p_offer_id and worker_id = auth.uid() and status = 'pending'
$$;

create or replace function public.raise_offer(p_job uuid, p_new_price numeric) returns public.jobs
language plpgsql security definer set search_path = public as $$
declare j public.jobs;
begin
  select * into j from public.jobs where id = p_job and customer_id = auth.uid() for update;
  if not found then raise exception 'Job not found'; end if;
  if j.status not in ('searching', 'no_match') then raise exception 'This job is no longer searching'; end if;
  if p_new_price < j.offer_price or p_new_price > j.max_price then
    raise exception 'New offer must be between % and %', public.rm(j.offer_price), public.rm(j.max_price);
  end if;
  -- Re-offer to everyone, including workers who passed at the lower price.
  delete from public.job_offers where job_id = j.id;
  update public.jobs set offer_price = p_new_price, status = 'searching',
                         search_started_at = now(), search_expires_at = now() + interval '2 minutes'
   where id = j.id;
  perform public.dispatch_job(j.id);
  select * into j from public.jobs where id = p_job;
  return j;
end $$;

-- ---------- the job itself ----------

create or replace function public.worker_update_status(p_job uuid, p_status public.job_status)
returns public.jobs language plpgsql security definer set search_path = public as $$
declare
  j public.jobs;
  v_name text := public.first_name(auth.uid());
begin
  select * into j from public.jobs where id = p_job and worker_id = auth.uid() for update;
  if not found then raise exception 'Job not found'; end if;
  if not ((j.status = 'accepted' and p_status = 'en_route')
       or (j.status in ('accepted', 'en_route') and p_status = 'arrived')
       or (j.status = 'arrived' and p_status = 'working')) then
    raise exception 'Cannot move this job from % to %', j.status, p_status;
  end if;

  update public.jobs set status = p_status,
         en_route_at = case when p_status = 'en_route' then now() else en_route_at end,
         arrived_at  = case when p_status = 'arrived'  then now() else arrived_at end,
         started_at  = case when p_status = 'working'  then now() else started_at end
   where id = j.id returning * into j;

  if p_status = 'en_route' then
    perform public.notify_user(j.customer_id, 'en_route', v_name || ' is on the way',
      'Open the app to see them on the map.', j.id);
  elsif p_status = 'arrived' then
    perform public.notify_user(j.customer_id, 'arrived', v_name || ' has arrived',
      'Your worker is at ' || j.area_label || '. Please meet them.', j.id);
  else
    perform public.notify_user(j.customer_id, 'working', 'Work has started',
      v_name || ' started on: ' || j.job_name || '.', j.id);
  end if;
  return j;
end $$;

-- Photo proof is required: the object must exist in the "proofs" bucket under the job's folder.
create or replace function public.complete_job(p_job uuid, p_proof_path text)
returns public.jobs language plpgsql security definer set search_path = public as $$
declare
  j public.jobs;
  v_fee numeric(10, 2);
  v_status text;
begin
  select * into j from public.jobs where id = p_job and worker_id = auth.uid() for update;
  if not found then raise exception 'Job not found'; end if;
  if j.status not in ('arrived', 'working') then raise exception 'You can only complete a job you are working on'; end if;
  if p_proof_path is null or p_proof_path not like j.id::text || '/%'
     or not exists (select 1 from storage.objects where bucket_id = 'proofs' and name = p_proof_path) then
    raise exception 'Upload a photo of the finished work first';
  end if;

  update public.jobs set status = 'completed', completed_at = now(), proof_path = p_proof_path,
         started_at = coalesce(started_at, now())
   where id = j.id returning * into j;

  v_fee := round(j.offer_price * 0.10, 2);
  v_status := case when j.payout_held then 'held' else 'pending' end;
  insert into public.wallet_entries (worker_id, job_id, kind, amount, status, available_at, note) values
    (auth.uid(), j.id, 'job_earning', j.offer_price, v_status, now() + interval '24 hours', j.job_name),
    (auth.uid(), j.id, 'platform_fee', -v_fee, v_status, now() + interval '24 hours', 'TukangGo fee (10%)');
  update public.workers set jobs_done = jobs_done + 1 where id = auth.uid();

  perform public.notify_user(j.customer_id, 'completed', 'Job complete',
    public.first_name(auth.uid()) || ' finished the job. Check the photo proof and leave a review.', j.id);
  perform public.notify_user(auth.uid(), 'earning', public.rm(j.offer_price - v_fee) || ' added to your wallet',
    'You can withdraw it in 24 hours unless the customer reports a problem.', j.id);
  return j;
end $$;

create or replace function public.cancel_job(p_job uuid) returns public.jobs
language plpgsql security definer set search_path = public as $$
declare j public.jobs;
begin
  select * into j from public.jobs where id = p_job and customer_id = auth.uid() for update;
  if not found then raise exception 'Job not found'; end if;
  if j.status not in ('searching', 'no_match', 'accepted', 'en_route') then
    raise exception 'This job can no longer be cancelled. Please report a problem instead.';
  end if;
  update public.jobs set status = 'cancelled', cancelled_at = now() where id = j.id returning * into j;
  update public.job_offers set status = 'expired' where job_id = j.id and status = 'pending';
  if j.worker_id is not null then
    perform public.notify_user(j.worker_id, 'cancelled', 'Job cancelled',
      'The customer cancelled: ' || j.job_name || '.', j.id);
  end if;
  return j;
end $$;

-- ---------- live location ----------

create or replace function public.set_online(p_online boolean) returns void
language plpgsql security definer set search_path = public as $$
begin
  if not public.has_role('worker') then raise exception 'Only worker accounts can go online'; end if;
  update public.workers set online = p_online where id = auth.uid();
end $$;

create or replace function public.update_my_location(p_lat double precision, p_lng double precision)
returns void language plpgsql security definer set search_path = public as $$
declare j record;
begin
  if not public.has_role('worker') then return; end if;
  insert into public.worker_locations (worker_id, lat, lng, updated_at)
  values (auth.uid(), p_lat, p_lng, now())
  on conflict (worker_id) do update set lat = excluded.lat, lng = excluded.lng, updated_at = now();

  for j in select * from public.jobs where worker_id = auth.uid()
           and status in ('accepted', 'en_route', 'arrived', 'working') loop
    update public.job_tracking set worker_lat = p_lat, worker_lng = p_lng, worker_at = now()
     where job_id = j.id;
    if j.status = 'en_route' and public.distance_km(p_lat, p_lng, j.lat, j.lng) < 0.2
       and exists (select 1 from public.job_tracking where job_id = j.id and not near_notified) then
      update public.job_tracking set near_notified = true where job_id = j.id;
      perform public.notify_user(j.customer_id, 'near', public.first_name(auth.uid()) || ' is almost there',
        'Less than 200 m away.', j.id);
    end if;
  end loop;
end $$;

create or replace function public.update_customer_location(p_job uuid, p_lat double precision, p_lng double precision)
returns void language sql security definer set search_path = public as $$
  update public.job_tracking t set customer_lat = p_lat, customer_lng = p_lng, customer_at = now()
  from public.jobs j
  where t.job_id = p_job and j.id = p_job and j.customer_id = auth.uid()
    and j.status in ('accepted', 'en_route', 'arrived', 'working')
$$;

-- ---------- reviews & favourites ----------

create or replace function public.set_favourite(p_worker uuid, p_on boolean) returns void
language plpgsql security definer set search_path = public as $$
declare v_rows int;
begin
  if not public.has_role('customer') then raise exception 'Only customers can favourite workers'; end if;
  if not p_on then
    delete from public.favourites where customer_id = auth.uid() and worker_id = p_worker;
    return;
  end if;
  if not exists (select 1 from public.jobs where customer_id = auth.uid() and worker_id = p_worker and status = 'completed') then
    raise exception 'You can favourite a worker after they finish a job for you';
  end if;
  insert into public.favourites (customer_id, worker_id) values (auth.uid(), p_worker) on conflict do nothing;
  get diagnostics v_rows = row_count;
  if v_rows > 0 then
    perform public.notify_user(p_worker, 'favourited', '⭐ ' || public.first_name(auth.uid()) || ' added you to favourites',
      'You''ll get first pick on their next jobs.', null);
  end if;
end $$;

create or replace function public.submit_review(p_job uuid, p_rating int, p_endorsements text[], p_comment text, p_favourite boolean)
returns void language plpgsql security definer set search_path = public as $$
declare j public.jobs;
begin
  select * into j from public.jobs where id = p_job and customer_id = auth.uid() and status = 'completed';
  if not found then raise exception 'You can review a job after it is completed'; end if;
  if p_rating is null or p_rating not between 1 and 5 then raise exception 'Rating must be 1 to 5 stars'; end if;
  if exists (select 1 from public.reviews where job_id = j.id) then raise exception 'You already reviewed this job'; end if;

  insert into public.reviews (job_id, customer_id, worker_id, rating, endorsements, comment)
  values (j.id, auth.uid(), j.worker_id, p_rating, coalesce(p_endorsements, '{}'), nullif(trim(p_comment), ''));
  update public.workers w set
    rating = (select round(avg(r.rating)::numeric, 2) from public.reviews r where r.worker_id = w.id),
    rating_count = (select count(*) from public.reviews r where r.worker_id = w.id)
  where w.id = j.worker_id;

  perform public.notify_user(j.worker_id, 'review', 'New ' || p_rating || '★ review',
    coalesce(nullif(trim(p_comment), ''), j.job_name), j.id);
  if p_favourite then perform public.set_favourite(j.worker_id, true); end if;
end $$;

create or replace function public.my_favourites()
returns table (worker_id uuid, full_name text, rating numeric, rating_count int, jobs_done int,
               categories text[], online boolean, since timestamptz)
language sql stable security definer set search_path = public as $$
  select w.id, p.full_name, w.rating, w.rating_count, w.jobs_done, w.categories, w.online, f.created_at
  from public.favourites f
  join public.workers w on w.id = f.worker_id
  join public.profiles p on p.id = w.id
  where f.customer_id = auth.uid() and not p.suspended
  order by w.online desc, f.created_at desc
$$;

create or replace function public.who_favourited_me()
returns table (customer_name text, since timestamptz)
language sql stable security definer set search_path = public as $$
  select public.first_name(f.customer_id), f.created_at
  from public.favourites f where f.worker_id = auth.uid()
  order by f.created_at desc
$$;

create or replace function public.wallet_summary()
returns table (pending numeric, available numeric, held numeric, paid numeric)
language sql stable security definer set search_path = public as $$
  select coalesce(sum(amount) filter (where status = 'pending'), 0),
         coalesce(sum(amount) filter (where status = 'available'), 0),
         coalesce(sum(amount) filter (where status = 'held'), 0),
         coalesce(-sum(amount) filter (where status = 'paid' and kind = 'payout'), 0)
  from public.wallet_entries where worker_id = auth.uid()
$$;

-- ---------- reports ----------

create or replace function public.create_report(p_job uuid, p_category text, p_description text, p_photo_paths text[])
returns uuid language plpgsql security definer set search_path = public as $$
declare
  v_role public.user_role;
  v_against uuid;
  v_id uuid;
  j public.jobs;
begin
  select role into v_role from public.profiles where id = auth.uid();
  if v_role is null then raise exception 'Please sign in'; end if;
  if exists (select 1 from unnest(coalesce(p_photo_paths, '{}')) as ph where ph not like auth.uid()::text || '/%') then
    raise exception 'Invalid photo';
  end if;

  if p_job is not null then
    select * into j from public.jobs where id = p_job and (customer_id = auth.uid() or worker_id = auth.uid());
    if not found then raise exception 'Job not found'; end if;
    v_against := case when j.customer_id = auth.uid() then j.worker_id else j.customer_id end;
    -- A customer report on a finished job freezes the worker's pending payout for review.
    if v_role = 'customer' and j.status = 'completed' then
      update public.jobs set payout_held = true where id = j.id;
      update public.wallet_entries set status = 'held' where job_id = j.id and status = 'pending';
    end if;
  end if;

  insert into public.reports (reporter_id, reporter_role, job_id, against_user_id, category, description, photo_paths)
  values (auth.uid(), v_role, p_job, v_against, p_category, trim(p_description), coalesce(p_photo_paths, '{}'))
  returning id into v_id;

  insert into public.notifications (user_id, kind, title, body, job_id)
  select id, 'new_report', 'New report: ' || p_category, left(trim(p_description), 140), p_job
  from public.profiles where role = 'admin';
  perform public.notify_user(auth.uid(), 'report_received', 'We received your report',
    'Our team will reply in My reports. Ref ' || upper(left(v_id::text, 8)) || '.', p_job);
  return v_id;
end $$;

create or replace function public.report_message_before_insert() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  new.from_admin := public.is_admin();
  return new;
end $$;

create trigger report_message_flag before insert on public.report_messages
  for each row execute function public.report_message_before_insert();

create or replace function public.report_message_after_insert() returns trigger
language plpgsql security definer set search_path = public as $$
declare r public.reports;
begin
  select * into r from public.reports where id = new.report_id;
  if new.from_admin then
    perform public.notify_user(r.reporter_id, 'report_reply', 'TukangGo support replied',
      left(new.body, 140), r.job_id);
    update public.reports set status = case when status = 'open' then 'in_progress' else status end,
                              updated_at = now() where id = r.id;
  else
    insert into public.notifications (user_id, kind, title, body, job_id)
    select id, 'report_reply', 'Reply on report ' || upper(left(r.id::text, 8)), left(new.body, 140), r.job_id
    from public.profiles where role = 'admin';
    update public.reports set updated_at = now() where id = r.id;
  end if;
  return new;
end $$;

create trigger report_message_notify after insert on public.report_messages
  for each row execute function public.report_message_after_insert();

create or replace function public.message_after_insert() returns trigger
language plpgsql security definer set search_path = public as $$
declare j public.jobs;
begin
  select * into j from public.jobs where id = new.job_id;
  perform public.notify_user(
    case when new.sender_id = j.customer_id then j.worker_id else j.customer_id end,
    'message', 'Message from ' || public.first_name(new.sender_id), left(new.body, 140), j.id);
  return new;
end $$;

create trigger message_notify after insert on public.messages
  for each row execute function public.message_after_insert();

-- ---------- admin actions ----------

create or replace function public.admin_update_report(p_report uuid, p_status public.report_status, p_notes text)
returns void language plpgsql security definer set search_path = public as $$
declare r public.reports;
begin
  if not public.is_admin() then raise exception 'Admins only'; end if;
  update public.reports set status = p_status, admin_notes = coalesce(p_notes, admin_notes), updated_at = now(),
         resolved_at = case when p_status in ('resolved', 'dismissed') then now() else null end
   where id = p_report returning * into r;
  if r.id is not null and p_status in ('resolved', 'dismissed') then
    perform public.notify_user(r.reporter_id, 'report_closed',
      'Report ' || upper(left(r.id::text, 8)) || ' ' || p_status::text, 'Open My reports for details.', r.job_id);
  end if;
end $$;

create or replace function public.admin_set_suspended(p_user uuid, p_suspended boolean)
returns void language plpgsql security definer set search_path = public as $$
begin
  if not public.is_admin() then raise exception 'Admins only'; end if;
  update public.profiles set suspended = p_suspended where id = p_user and role <> 'admin';
  if p_suspended then update public.workers set online = false where id = p_user; end if;
end $$;

create or replace function public.admin_set_payout_hold(p_job uuid, p_hold boolean)
returns void language plpgsql security definer set search_path = public as $$
begin
  if not public.is_admin() then raise exception 'Admins only'; end if;
  update public.jobs set payout_held = p_hold where id = p_job;
  if p_hold then
    update public.wallet_entries set status = 'held' where job_id = p_job and status in ('pending', 'available');
  else
    update public.wallet_entries
       set status = case when available_at <= now() then 'available' else 'pending' end
     where job_id = p_job and status = 'held';
  end if;
end $$;

create or replace function public.admin_set_licences(p_worker uuid, p_licences text[])
returns void language plpgsql security definer set search_path = public as $$
begin
  if not public.is_admin() then raise exception 'Admins only'; end if;
  update public.workers set licences = coalesce(p_licences, '{}') where id = p_worker;
end $$;

-- ---------- housekeeping (run every 30 s by pg_cron) ----------

create or replace function public.run_maintenance() returns void
language plpgsql security definer set search_path = public as $$
declare j record;
begin
  update public.job_offers set status = 'expired' where status = 'pending' and expires_at <= now();

  -- Workers who came online since the job was posted get an offer too.
  for j in select id from public.jobs where status = 'searching' and search_expires_at > now() loop
    perform public.dispatch_job(j.id);
  end loop;

  -- Nobody accepted: stop searching and nudge the customer.
  for j in update public.jobs set status = 'no_match'
           where status = 'searching' and search_expires_at <= now() returning * loop
    update public.job_offers set status = 'expired' where job_id = j.id and status = 'pending';
    perform public.notify_user(j.customer_id, 'nudge', 'No worker accepted at ' || public.rm(j.offer_price),
      case when j.offer_price < j.max_price
           then 'Raising your offer towards ' || public.rm(j.max_price) || ' helps match better-rated workers faster.'
           else 'Workers nearby are busy right now. Try again in a few minutes.' end,
      j.id);
  end loop;

  update public.wallet_entries set status = 'available' where status = 'pending' and available_at <= now();
end $$;

-- Internal helpers must not be callable from the apps.
revoke execute on function public.dispatch_job(uuid) from public, anon, authenticated;
revoke execute on function public.notify_user(uuid, text, text, text, uuid) from public, anon, authenticated;
revoke execute on function public.run_maintenance() from public, anon, authenticated;
revoke execute on function public.handle_new_user() from public, anon, authenticated;
