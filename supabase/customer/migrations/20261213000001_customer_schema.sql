-- =====================================================================
-- TukangGo CUSTOMER project (its own Supabase project, its own logins).
--
-- Holds customer accounts (and admins) plus the shared MARKETPLACE:
--   jobs, offers, live tracking, chat, reviews, favourites, proof photos.
-- Worker accounts and worker-private data live in the WORKER project.
--
-- This project trusts worker logins (Authentication > Third-Party Auth >
-- Custom OIDC = the worker project's issuer), so the worker app can read
-- and act on its own offers/jobs here. current_worker() tells them apart.
-- For worker-side data it calls the worker project's bridge_* functions
-- over HTTP with a shared secret kept in Vault (see customer_settings).
--
-- Run after creating the project: this file, then settings.example.sql.
-- =====================================================================

create extension if not exists http with schema extensions;
create extension if not exists pg_cron;

create schema if not exists private;
revoke all on schema private from public, anon, authenticated;

-- worker_url, worker_anon_key, customer_issuer, worker_issuer (see settings.example.sql)
create table private.settings (key text primary key, value text not null);

create type public.user_role as enum ('customer', 'admin');
create type public.job_status as enum (
  'searching',  -- offers going out to workers
  'no_match',   -- nobody accepted in time; customer is nudged to raise the offer
  'accepted',   -- worker accepted; full address + live GPS unlocked for that worker
  'en_route',   -- worker is on the way
  'arrived',    -- worker swiped "arrived"
  'working',
  'completed',  -- photo proof uploaded, earnings credited (in the worker project)
  'cancelled'
);
create type public.offer_status as enum ('pending', 'accepted', 'declined', 'expired', 'taken');
create type public.report_status as enum ('open', 'in_progress', 'resolved', 'dismissed');

-- Customers (and admins). Workers are not here.
create table public.profiles (
  id uuid primary key references auth.users (id) on delete cascade,
  role public.user_role not null default 'customer',
  full_name text not null default '',
  phone text,
  phone_verified boolean not null default false,
  suspended boolean not null default false,
  created_at timestamptz not null default now()
);

create table public.service_categories (
  id text primary key,
  name text not null,
  icon text not null,
  sort int not null default 0
);

create table public.job_types (
  id serial primary key,
  category_id text not null references public.service_categories (id),
  name text not null,
  min_price numeric(10, 2) not null,
  max_price numeric(10, 2) not null,
  requires_licence text,
  active boolean not null default true,
  check (min_price > 0 and max_price >= min_price)
);

-- Marketplace reputation of a worker (worker ids come from the worker project).
create table public.worker_stats (
  worker_id uuid primary key,
  rating numeric(3, 2) not null default 0,
  rating_count int not null default 0,
  jobs_done int not null default 0
);

create table public.jobs (
  id uuid primary key default gen_random_uuid(),
  customer_id uuid not null references public.profiles (id),
  customer_name text not null default '',
  customer_phone text,
  worker_id uuid,                -- worker project user id
  worker_name text,              -- copied when the worker accepts
  worker_phone text,
  job_type_id int not null references public.job_types (id),
  job_name text not null,
  category_id text not null,
  requires_licence text,
  min_price numeric(10, 2) not null,
  max_price numeric(10, 2) not null,
  offer_price numeric(10, 2) not null,
  note text,
  address_full text not null,    -- only the assigned worker can read the job row
  area_label text not null,
  lat double precision not null,
  lng double precision not null,
  preferred_worker_id uuid,
  status public.job_status not null default 'searching',
  proof_path text,
  payout_held boolean not null default false,
  search_started_at timestamptz not null default now(),
  search_expires_at timestamptz not null default now() + interval '2 minutes',
  created_at timestamptz not null default now(),
  accepted_at timestamptz,
  en_route_at timestamptz,
  arrived_at timestamptz,
  started_at timestamptz,
  completed_at timestamptz,
  cancelled_at timestamptz
);
create index jobs_customer_idx on public.jobs (customer_id, created_at desc);
create index jobs_worker_idx on public.jobs (worker_id, created_at desc);
create index jobs_status_idx on public.jobs (status);

create table public.job_offers (
  id bigint generated always as identity primary key,
  job_id uuid not null references public.jobs (id) on delete cascade,
  worker_id uuid not null,
  priority boolean not null default false,
  distance_km double precision not null,
  visible_at timestamptz not null default now(),
  expires_at timestamptz not null,
  status public.offer_status not null default 'pending',
  created_at timestamptz not null default now(),
  unique (job_id, worker_id)
);
create index job_offers_worker_idx on public.job_offers (worker_id, status);

create table public.job_tracking (
  job_id uuid primary key references public.jobs (id) on delete cascade,
  worker_lat double precision,
  worker_lng double precision,
  worker_at timestamptz,
  customer_lat double precision,
  customer_lng double precision,
  customer_at timestamptz,
  near_notified boolean not null default false
);

create table public.messages (
  id bigint generated always as identity primary key,
  job_id uuid not null references public.jobs (id) on delete cascade,
  sender_id uuid not null,
  sender_role text not null default 'customer' check (sender_role in ('customer', 'worker')),
  body text not null check (length(body) between 1 and 2000),
  created_at timestamptz not null default now()
);
create index messages_job_idx on public.messages (job_id, id);

create table public.favourites (
  customer_id uuid not null references public.profiles (id) on delete cascade,
  worker_id uuid not null,
  created_at timestamptz not null default now(),
  primary key (customer_id, worker_id)
);
create index favourites_worker_idx on public.favourites (worker_id);

create table public.reviews (
  job_id uuid primary key references public.jobs (id) on delete cascade,
  customer_id uuid not null references public.profiles (id),
  worker_id uuid not null,
  rating int not null check (rating between 1 and 5),
  endorsements text[] not null default '{}',
  comment text,
  created_at timestamptz not null default now()
);

-- Customer notifications (worker notifications live in the worker project).
create table public.notifications (
  id bigint generated always as identity primary key,
  user_id uuid not null references public.profiles (id) on delete cascade,
  kind text not null,
  title text not null,
  body text not null default '',
  job_id uuid references public.jobs (id) on delete set null,
  read boolean not null default false,
  created_at timestamptz not null default now()
);
create index notifications_user_idx on public.notifications (user_id, id desc);

-- Customer reports (worker reports live in the worker project).
create table public.reports (
  id uuid primary key default gen_random_uuid(),
  reporter_id uuid not null references public.profiles (id),
  reporter_role text not null default 'customer',
  job_id uuid references public.jobs (id),
  against_user_id uuid,
  category text not null,
  description text not null check (length(description) between 5 and 4000),
  photo_paths text[] not null default '{}',
  status public.report_status not null default 'open',
  admin_notes text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  resolved_at timestamptz
);
create index reports_status_idx on public.reports (status, created_at desc);
create index reports_reporter_idx on public.reports (reporter_id, created_at desc);

create table public.report_messages (
  id bigint generated always as identity primary key,
  report_id uuid not null references public.reports (id) on delete cascade,
  sender_id uuid not null references public.profiles (id),
  from_admin boolean not null default false,
  body text not null check (length(body) between 1 and 4000),
  created_at timestamptz not null default now()
);
create index report_messages_report_idx on public.report_messages (report_id, id);

-- ---------------------------------------------------------------- helpers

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

create or replace function public.first_word(p_name text) returns text language sql immutable as $$
  select coalesce(nullif(split_part(trim(coalesce(p_name, '')), ' ', 1), ''), 'Someone')
$$;

create or replace function private.setting(k text) returns text
language sql stable security definer set search_path = '' as $$
  select value from private.settings where key = k
$$;

-- A login issued by this (customer) project.
create or replace function public.is_customer_login() returns boolean
language sql stable security definer set search_path = public as $$
  select coalesce(auth.jwt() ->> 'iss', '') = private.setting('customer_issuer')
$$;

-- The signed-in worker's id (worker-project login), or null.
create or replace function public.current_worker() returns uuid
language sql stable security definer set search_path = public as $$
  select case when coalesce(auth.jwt() ->> 'iss', '') = private.setting('worker_issuer') then auth.uid() end
$$;

create or replace function public.is_admin() returns boolean
language sql stable security definer set search_path = public as $$
  select public.is_customer_login()
     and exists (select 1 from public.profiles where id = auth.uid() and role = 'admin' and not suspended)
$$;

-- The signed-in customer, verified and not suspended; raises otherwise.
create or replace function public.require_customer() returns public.profiles
language plpgsql stable security definer set search_path = public as $$
declare p public.profiles;
begin
  if not public.is_customer_login() then raise exception 'Please sign in with a customer account'; end if;
  select * into p from public.profiles where id = auth.uid() and role = 'customer';
  if not found then raise exception 'Please sign in with a customer account'; end if;
  if p.suspended then raise exception 'Your account is suspended'; end if;
  if not p.phone_verified then raise exception 'Please verify your phone number first'; end if;
  return p;
end $$;

create or replace function public.require_worker() returns uuid
language plpgsql stable as $$
declare v uuid := public.current_worker();
begin
  if v is null then raise exception 'Please sign in with a worker account'; end if;
  return v;
end $$;

create or replace function public.notify_user(p_user uuid, p_kind text, p_title text, p_body text, p_job uuid default null)
returns void language sql security definer set search_path = public as $$
  insert into public.notifications (user_id, kind, title, body, job_id)
  select p_user, p_kind, p_title, coalesce(p_body, ''), p_job
  where exists (select 1 from public.profiles where id = p_user)
$$;

-- ---------------------------------------------------------------- bridge to the worker project

-- Calls public.<fn> in the worker project with the shared secret. Raises on failure.
create or replace function private.worker_rpc(p_fn text, p_body jsonb) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
  v_secret text;
  v_key text := private.setting('worker_anon_key');
  r extensions.http_response;
begin
  select decrypted_secret into v_secret from vault.decrypted_secrets where name = 'worker_bridge_secret';
  if v_secret is null then raise exception 'Worker bridge is not configured'; end if;
  perform extensions.http_set_curlopt('CURLOPT_TIMEOUT_MS', '8000');
  r := extensions.http((
    'POST',
    private.setting('worker_url') || '/rest/v1/rpc/' || p_fn,
    array[extensions.http_header('apikey', v_key), extensions.http_header('Authorization', 'Bearer ' || v_key)],
    'application/json',
    (coalesce(p_body, '{}'::jsonb) || jsonb_build_object('p_secret', v_secret))::text
  )::extensions.http_request);
  if r.status not between 200 and 299 then
    raise exception 'Worker service error (%): %', r.status, left(coalesce(r.content, ''), 300);
  end if;
  return case when coalesce(r.content, '') = '' then null else r.content::jsonb end;
end $$;

-- Notifications to workers are best-effort: a failure never blocks the marketplace action.
create or replace function private.notify_worker(p_worker uuid, p_kind text, p_title text, p_body text, p_job uuid)
returns void language plpgsql security definer set search_path = '' as $$
begin
  if p_worker is null then return; end if;
  perform private.worker_rpc('bridge_notify', jsonb_build_object(
    'p_worker', p_worker, 'p_kind', p_kind, 'p_title', p_title, 'p_body', coalesce(p_body, ''), 'p_job', p_job));
exception when others then
  raise warning 'notify_worker failed: %', sqlerrm;
end $$;

-- ---------------------------------------------------------------- sign-up & phone

create or replace function public.handle_new_user() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  insert into public.profiles (id, full_name, phone)
  values (new.id,
          coalesce(new.raw_user_meta_data ->> 'full_name', new.raw_user_meta_data ->> 'name', ''),
          new.raw_user_meta_data ->> 'phone');
  return new;
end $$;

create trigger on_auth_user_created
  after insert on auth.users for each row execute function public.handle_new_user();

create or replace function public.handle_user_phone_verified() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  if new.phone_confirmed_at is not null and coalesce(new.phone, '') <> ''
     and (old.phone_confirmed_at is distinct from new.phone_confirmed_at or old.phone is distinct from new.phone) then
    update public.profiles set phone = '+' || ltrim(new.phone, '+'), phone_verified = true where id = new.id;
  end if;
  return new;
end $$;

create trigger on_auth_user_phone_verified
  after update of phone, phone_confirmed_at on auth.users
  for each row execute function public.handle_user_phone_verified();

create or replace function public.update_my_profile(p_full_name text, p_phone text)
returns void language plpgsql security definer set search_path = public as $$
begin
  if not public.is_customer_login() then raise exception 'Please sign in with a customer account'; end if;
  update public.profiles set full_name = coalesce(nullif(trim(p_full_name), ''), full_name) where id = auth.uid();
end $$;

-- ---------------------------------------------------------------- matching

-- Sends offers for a searching job to nearby workers found in the worker project.
-- Favourited / requested workers get 15 seconds alone first.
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
  -- already offered, or busy on another job (free plan: one active job at a time)
  v_exclude := array(select worker_id from public.job_offers where job_id = j.id)
            || array(select worker_id from public.jobs where worker_id is not null
                       and status in ('accepted', 'en_route', 'arrived', 'working'));

  v_found := private.worker_rpc('bridge_nearby_workers', jsonb_build_object(
    'p_lat', j.lat, 'p_lng', j.lng, 'p_category', j.category_id, 'p_licence', j.requires_licence,
    'p_favourites', to_jsonb(v_favs), 'p_exclude', to_jsonb(v_exclude)));

  insert into public.job_offers (job_id, worker_id, priority, distance_km, visible_at, expires_at)
  select j.id, (x ->> 'worker_id')::uuid, coalesce((x ->> 'favourite')::boolean, false),
         (x ->> 'distance_km')::double precision, now(), now() + interval '45 seconds'
  from jsonb_array_elements(coalesce(v_found, '[]'::jsonb)) as x
  on conflict (job_id, worker_id) do nothing;
  get diagnostics v_count = row_count;

  if exists (select 1 from public.job_offers where job_id = j.id and priority) then
    v_open_at := j.search_started_at + interval '15 seconds';
    update public.job_offers set visible_at = v_open_at, expires_at = v_open_at + interval '45 seconds'
     where job_id = j.id and not priority and status = 'pending' and visible_at < v_open_at;
  end if;
  return v_count;
end $$;

create or replace function public.request_job(
  p_job_type_id int, p_offer_price numeric, p_note text, p_address_full text, p_area_label text,
  p_lat double precision, p_lng double precision, p_preferred_worker_id uuid default null)
returns public.jobs language plpgsql security definer set search_path = public as $$
declare
  me public.profiles := public.require_customer();
  t public.job_types;
  j public.jobs;
begin
  select * into t from public.job_types where id = p_job_type_id and active;
  if not found then raise exception 'Unknown job type'; end if;
  if p_offer_price is null or p_offer_price < t.min_price or p_offer_price > t.max_price then
    raise exception 'Your offer must be between % and %', public.rm(t.min_price), public.rm(t.max_price);
  end if;
  if coalesce(trim(p_address_full), '') = '' then raise exception 'Please enter the service address'; end if;
  if (select count(*) from public.jobs where customer_id = me.id
      and status in ('searching', 'accepted', 'en_route', 'arrived', 'working')) >= 3 then
    raise exception 'You already have 3 active jobs';
  end if;

  insert into public.jobs (customer_id, customer_name, customer_phone, job_type_id, job_name, category_id,
                           requires_licence, min_price, max_price, offer_price, note, address_full, area_label,
                           lat, lng, preferred_worker_id)
  values (me.id, me.full_name, me.phone, t.id, t.name, t.category_id, t.requires_licence, t.min_price, t.max_price,
          p_offer_price, nullif(trim(p_note), ''), trim(p_address_full),
          coalesce(nullif(trim(p_area_label), ''), 'Nearby'), p_lat, p_lng, p_preferred_worker_id)
  returning * into j;
  insert into public.job_tracking (job_id) values (j.id);

  -- If the worker project can't be reached, the 30-second maintenance job retries.
  begin
    perform public.dispatch_job(j.id);
  exception when others then
    raise warning 'dispatch failed for %: %', j.id, sqlerrm;
  end;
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
  where o.worker_id = public.current_worker() and o.status = 'pending' and j.status = 'searching'
    and o.visible_at <= now() and o.expires_at > now()
  order by o.priority desc, o.created_at
$$;

create or replace function public.accept_offer(p_offer_id bigint) returns uuid
language plpgsql security definer set search_path = public as $$
declare
  v_worker uuid := public.require_worker();
  o public.job_offers;
  j public.jobs;
  card jsonb;
begin
  select * into o from public.job_offers where id = p_offer_id and worker_id = v_worker for update;
  if not found then raise exception 'Offer not found'; end if;
  if o.status <> 'pending' or o.expires_at <= now() then raise exception 'This offer has expired'; end if;
  if o.visible_at > now() then raise exception 'This offer is not open yet'; end if;

  card := private.worker_rpc('bridge_worker_card', jsonb_build_object('p_worker', v_worker)) -> 0;
  if card is null then raise exception 'Worker account not found'; end if;
  if (card ->> 'suspended')::boolean then raise exception 'Your account is suspended'; end if;
  if not (card ->> 'phone_verified')::boolean then raise exception 'Please verify your phone number first'; end if;

  if exists (select 1 from public.jobs where worker_id = v_worker
             and status in ('accepted', 'en_route', 'arrived', 'working')) then
    raise exception 'Finish your current job first';
  end if;

  update public.jobs set worker_id = v_worker, worker_name = card ->> 'full_name', worker_phone = card ->> 'phone',
                         status = 'accepted', accepted_at = now()
   where id = o.job_id and status = 'searching'
  returning * into j;
  if not found then raise exception 'Another worker already took this job'; end if;

  update public.job_offers
     set status = case when id = o.id then 'accepted'::public.offer_status else 'taken'::public.offer_status end
   where job_id = j.id and status = 'pending';
  insert into public.worker_stats (worker_id) values (v_worker) on conflict do nothing;

  perform public.notify_user(j.customer_id, 'job_accepted',
    public.first_word(j.worker_name) || ' accepted your job',
    j.job_name || ' · ' || public.rm(j.offer_price) || '. You can track them live now.', j.id);
  return j.id;
end $$;

create or replace function public.decline_offer(p_offer_id bigint) returns void
language sql security definer set search_path = public as $$
  update public.job_offers set status = 'declined'
  where id = p_offer_id and worker_id = public.current_worker() and status = 'pending'
$$;

create or replace function public.raise_offer(p_job uuid, p_new_price numeric) returns public.jobs
language plpgsql security definer set search_path = public as $$
declare j public.jobs;
begin
  if not public.is_customer_login() then raise exception 'Job not found'; end if;
  select * into j from public.jobs where id = p_job and customer_id = auth.uid() for update;
  if not found then raise exception 'Job not found'; end if;
  if j.status not in ('searching', 'no_match') then raise exception 'This job is no longer searching'; end if;
  if p_new_price < j.offer_price or p_new_price > j.max_price then
    raise exception 'New offer must be between % and %', public.rm(j.offer_price), public.rm(j.max_price);
  end if;
  delete from public.job_offers where job_id = j.id;
  update public.jobs set offer_price = p_new_price, status = 'searching',
                         search_started_at = now(), search_expires_at = now() + interval '2 minutes'
   where id = j.id;
  begin
    perform public.dispatch_job(j.id);
  exception when others then
    raise warning 'dispatch failed for %: %', j.id, sqlerrm;
  end;
  select * into j from public.jobs where id = p_job;
  return j;
end $$;

-- ---------------------------------------------------------------- the job itself

create or replace function public.worker_update_status(p_job uuid, p_status public.job_status)
returns public.jobs language plpgsql security definer set search_path = public as $$
declare
  v_worker uuid := public.require_worker();
  j public.jobs;
  v_name text;
begin
  select * into j from public.jobs where id = p_job and worker_id = v_worker for update;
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

  v_name := public.first_word(j.worker_name);
  if p_status = 'en_route' then
    perform public.notify_user(j.customer_id, 'en_route', v_name || ' is on the way', 'Open the app to see them on the map.', j.id);
  elsif p_status = 'arrived' then
    perform public.notify_user(j.customer_id, 'arrived', v_name || ' has arrived',
      'Your worker is at ' || j.area_label || '. Please meet them.', j.id);
  else
    perform public.notify_user(j.customer_id, 'working', 'Work has started', v_name || ' started on: ' || j.job_name || '.', j.id);
  end if;
  return j;
end $$;

-- Photo proof is required. Earnings are credited in the worker project's wallet.
create or replace function public.complete_job(p_job uuid, p_proof_path text)
returns public.jobs language plpgsql security definer set search_path = public as $$
declare
  v_worker uuid := public.require_worker();
  j public.jobs;
begin
  select * into j from public.jobs where id = p_job and worker_id = v_worker for update;
  if not found then raise exception 'Job not found'; end if;
  if j.status not in ('arrived', 'working') then raise exception 'You can only complete a job you are working on'; end if;
  if p_proof_path is null or p_proof_path not like j.id::text || '/%'
     or not exists (select 1 from storage.objects where bucket_id = 'proofs' and name = p_proof_path) then
    raise exception 'Upload a photo of the finished work first';
  end if;

  update public.jobs set status = 'completed', completed_at = now(), proof_path = p_proof_path,
         started_at = coalesce(started_at, now())
   where id = j.id returning * into j;
  insert into public.worker_stats (worker_id, jobs_done) values (v_worker, 1)
  on conflict (worker_id) do update set jobs_done = public.worker_stats.jobs_done + 1;

  -- If the wallet can't be credited, the whole completion is rolled back so the worker can retry.
  perform private.worker_rpc('bridge_credit_job', jsonb_build_object(
    'p_worker', v_worker, 'p_job', j.id, 'p_price', j.offer_price, 'p_job_name', j.job_name, 'p_held', j.payout_held));

  perform public.notify_user(j.customer_id, 'completed', 'Job complete',
    public.first_word(j.worker_name) || ' finished the job. Check the photo proof and leave a review.', j.id);
  return j;
end $$;

create or replace function public.cancel_job(p_job uuid) returns public.jobs
language plpgsql security definer set search_path = public as $$
declare j public.jobs;
begin
  if not public.is_customer_login() then raise exception 'Job not found'; end if;
  select * into j from public.jobs where id = p_job and customer_id = auth.uid() for update;
  if not found then raise exception 'Job not found'; end if;
  if j.status not in ('searching', 'no_match', 'accepted', 'en_route') then
    raise exception 'This job can no longer be cancelled. Please report a problem instead.';
  end if;
  update public.jobs set status = 'cancelled', cancelled_at = now() where id = j.id returning * into j;
  update public.job_offers set status = 'expired' where job_id = j.id and status = 'pending';
  perform private.notify_worker(j.worker_id, 'cancelled', 'Job cancelled', 'The customer cancelled: ' || j.job_name || '.', j.id);
  return j;
end $$;

-- ---------------------------------------------------------------- live location

-- Worker app sends its GPS here while it has an active job (and to the worker project for matching).
create or replace function public.update_job_tracking(p_lat double precision, p_lng double precision)
returns void language plpgsql security definer set search_path = public as $$
declare
  v_worker uuid := public.current_worker();
  j record;
begin
  if v_worker is null then return; end if;
  for j in select * from public.jobs where worker_id = v_worker
           and status in ('accepted', 'en_route', 'arrived', 'working') loop
    update public.job_tracking set worker_lat = p_lat, worker_lng = p_lng, worker_at = now() where job_id = j.id;
    if j.status = 'en_route' and public.distance_km(p_lat, p_lng, j.lat, j.lng) < 0.2
       and exists (select 1 from public.job_tracking where job_id = j.id and not near_notified) then
      update public.job_tracking set near_notified = true where job_id = j.id;
      perform public.notify_user(j.customer_id, 'near', public.first_word(j.worker_name) || ' is almost there',
        'Less than 200 m away.', j.id);
    end if;
  end loop;
end $$;

create or replace function public.update_customer_location(p_job uuid, p_lat double precision, p_lng double precision)
returns void language sql security definer set search_path = public as $$
  update public.job_tracking t set customer_lat = p_lat, customer_lng = p_lng, customer_at = now()
  from public.jobs j
  where t.job_id = p_job and j.id = p_job and public.is_customer_login() and j.customer_id = auth.uid()
    and j.status in ('accepted', 'en_route', 'arrived', 'working')
$$;

-- ---------------------------------------------------------------- reviews & favourites

create or replace function public.set_favourite(p_worker uuid, p_on boolean) returns void
language plpgsql security definer set search_path = public as $$
declare
  me public.profiles := public.require_customer();
  v_rows int;
begin
  if not p_on then
    delete from public.favourites where customer_id = me.id and worker_id = p_worker;
    return;
  end if;
  if not exists (select 1 from public.jobs where customer_id = me.id and worker_id = p_worker and status = 'completed') then
    raise exception 'You can favourite a worker after they finish a job for you';
  end if;
  insert into public.favourites (customer_id, worker_id) values (me.id, p_worker) on conflict do nothing;
  get diagnostics v_rows = row_count;
  if v_rows > 0 then
    perform private.notify_worker(p_worker, 'favourited', '⭐ ' || public.first_word(me.full_name) || ' added you to favourites',
      'You''ll get first pick on their next jobs.', null);
  end if;
end $$;

create or replace function public.submit_review(p_job uuid, p_rating int, p_endorsements text[], p_comment text, p_favourite boolean)
returns void language plpgsql security definer set search_path = public as $$
declare j public.jobs;
begin
  if not public.is_customer_login() then raise exception 'You can review a job after it is completed'; end if;
  select * into j from public.jobs where id = p_job and customer_id = auth.uid() and status = 'completed';
  if not found then raise exception 'You can review a job after it is completed'; end if;
  if p_rating is null or p_rating not between 1 and 5 then raise exception 'Rating must be 1 to 5 stars'; end if;
  if exists (select 1 from public.reviews where job_id = j.id) then raise exception 'You already reviewed this job'; end if;

  insert into public.reviews (job_id, customer_id, worker_id, rating, endorsements, comment)
  values (j.id, auth.uid(), j.worker_id, p_rating, coalesce(p_endorsements, '{}'), nullif(trim(p_comment), ''));
  insert into public.worker_stats (worker_id) values (j.worker_id) on conflict do nothing;
  update public.worker_stats s set
    rating = (select round(avg(r.rating)::numeric, 2) from public.reviews r where r.worker_id = s.worker_id),
    rating_count = (select count(*) from public.reviews r where r.worker_id = s.worker_id)
  where s.worker_id = j.worker_id;

  perform private.notify_worker(j.worker_id, 'review', 'New ' || p_rating || '★ review',
    coalesce(nullif(trim(p_comment), ''), j.job_name), j.id);
  if p_favourite then perform public.set_favourite(j.worker_id, true); end if;
end $$;

-- The customer's favourite workers, with live details from the worker project.
create or replace function public.my_favourites()
returns table (worker_id uuid, full_name text, rating numeric, rating_count int, jobs_done int,
               categories text[], online boolean, since timestamptz)
language plpgsql stable security definer set search_path = public as $$
declare v_ids uuid[]; v_cards jsonb;
begin
  if not public.is_customer_login() then return; end if;
  v_ids := array(select f.worker_id from public.favourites f where f.customer_id = auth.uid());
  if cardinality(v_ids) = 0 then return; end if;
  v_cards := private.worker_rpc('bridge_workers_public', jsonb_build_object('p_workers', to_jsonb(v_ids)));
  return query
  select f.worker_id, c.full_name, coalesce(s.rating, 0), coalesce(s.rating_count, 0), coalesce(s.jobs_done, 0),
         c.categories, c.online, f.created_at
  from public.favourites f
  join jsonb_to_recordset(coalesce(v_cards, '[]'::jsonb))
       as c(id uuid, full_name text, categories text[], online boolean, suspended boolean) on c.id = f.worker_id
  left join public.worker_stats s on s.worker_id = f.worker_id
  where f.customer_id = auth.uid() and not c.suspended
  order by c.online desc, f.created_at desc;
end $$;

-- Worker app: customers who favourited me (first names only).
create or replace function public.who_favourited_me()
returns table (customer_name text, since timestamptz)
language sql stable security definer set search_path = public as $$
  select public.first_word(p.full_name), f.created_at
  from public.favourites f join public.profiles p on p.id = f.customer_id
  where f.worker_id = public.current_worker()
  order by f.created_at desc
$$;

-- ---------------------------------------------------------------- reports (customer side)

create or replace function public.create_report(p_job uuid, p_category text, p_description text, p_photo_paths text[])
returns uuid language plpgsql security definer set search_path = public as $$
declare
  v_id uuid;
  j public.jobs;
begin
  if not public.is_customer_login() or not exists (select 1 from public.profiles where id = auth.uid()) then
    raise exception 'Please sign in';
  end if;
  if exists (select 1 from unnest(coalesce(p_photo_paths, '{}')) as ph where ph not like auth.uid()::text || '/%') then
    raise exception 'Invalid photo';
  end if;
  if p_job is not null then
    select * into j from public.jobs where id = p_job and customer_id = auth.uid();
    if not found then raise exception 'Job not found'; end if;
    -- A report on a finished job freezes the worker's pending payout until an admin releases it.
    if j.status = 'completed' then
      update public.jobs set payout_held = true where id = j.id;
      begin
        perform private.worker_rpc('bridge_set_payout_hold', jsonb_build_object('p_job', j.id, 'p_hold', true));
      exception when others then
        raise warning 'payout hold failed for %: %', j.id, sqlerrm;
      end;
    end if;
  end if;

  insert into public.reports (reporter_id, job_id, against_user_id, category, description, photo_paths)
  values (auth.uid(), p_job, j.worker_id, p_category, trim(p_description), coalesce(p_photo_paths, '{}'))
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
    perform public.notify_user(r.reporter_id, 'report_reply', 'TukangGo support replied', left(new.body, 140), r.job_id);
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

-- ---------------------------------------------------------------- chat

create or replace function public.message_before_insert() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  new.sender_role := case when public.current_worker() is not null then 'worker' else 'customer' end;
  return new;
end $$;
create trigger message_role before insert on public.messages
  for each row execute function public.message_before_insert();

create or replace function public.message_after_insert() returns trigger
language plpgsql security definer set search_path = public as $$
declare j public.jobs;
begin
  select * into j from public.jobs where id = new.job_id;
  if new.sender_role = 'customer' then
    perform private.notify_worker(j.worker_id, 'message', 'Message from ' || public.first_word(j.customer_name),
      left(new.body, 140), j.id);
  else
    perform public.notify_user(j.customer_id, 'message', 'Message from ' || public.first_word(j.worker_name),
      left(new.body, 140), j.id);
  end if;
  return new;
end $$;
create trigger message_notify after insert on public.messages
  for each row execute function public.message_after_insert();

-- ---------------------------------------------------------------- admin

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

-- Customers only. Workers are suspended in the worker project.
create or replace function public.admin_set_suspended(p_user uuid, p_suspended boolean)
returns void language plpgsql security definer set search_path = public as $$
begin
  if not public.is_admin() then raise exception 'Admins only'; end if;
  update public.profiles set suspended = p_suspended where id = p_user and role <> 'admin';
end $$;

create or replace function public.admin_set_payout_hold(p_job uuid, p_hold boolean)
returns void language plpgsql security definer set search_path = public as $$
begin
  if not public.is_admin() then raise exception 'Admins only'; end if;
  update public.jobs set payout_held = p_hold where id = p_job;
  perform private.worker_rpc('bridge_set_payout_hold', jsonb_build_object('p_job', p_job, 'p_hold', p_hold));
end $$;

-- ---------------------------------------------------------------- housekeeping (pg_cron, every 30 s)

create or replace function public.run_maintenance() returns void
language plpgsql security definer set search_path = public as $$
declare j record;
begin
  update public.job_offers set status = 'expired' where status = 'pending' and expires_at <= now();

  -- Workers who came online since the job was posted get an offer too.
  for j in select id from public.jobs where status = 'searching' and search_expires_at > now() loop
    begin
      perform public.dispatch_job(j.id);
    exception when others then
      raise warning 'dispatch failed for %: %', j.id, sqlerrm;
    end;
  end loop;

  for j in update public.jobs set status = 'no_match'
           where status = 'searching' and search_expires_at <= now() returning * loop
    update public.job_offers set status = 'expired' where job_id = j.id and status = 'pending';
    perform public.notify_user(j.customer_id, 'nudge', 'No worker accepted at ' || public.rm(j.offer_price),
      case when j.offer_price < j.max_price
           then 'Raising your offer towards ' || public.rm(j.max_price) || ' helps match better-rated workers faster.'
           else 'Workers nearby are busy right now. Try again in a few minutes.' end,
      j.id);
  end loop;
end $$;
select cron.schedule('tukanggo-maintenance', '30 seconds', $$select public.run_maintenance()$$);

-- ---------------------------------------------------------------- row level security

alter table public.profiles enable row level security;
alter table public.service_categories enable row level security;
alter table public.job_types enable row level security;
alter table public.worker_stats enable row level security;
alter table public.jobs enable row level security;
alter table public.job_offers enable row level security;
alter table public.job_tracking enable row level security;
alter table public.messages enable row level security;
alter table public.favourites enable row level security;
alter table public.reviews enable row level security;
alter table public.notifications enable row level security;
alter table public.reports enable row level security;
alter table public.report_messages enable row level security;

create policy profiles_read on public.profiles for select to authenticated
  using ((id = auth.uid() and public.is_customer_login()) or public.is_admin());
create policy categories_read on public.service_categories for select to anon, authenticated using (true);
create policy job_types_read on public.job_types for select to anon, authenticated using (true);
create policy worker_stats_read on public.worker_stats for select to authenticated using (true);
create policy reviews_read on public.reviews for select to authenticated using (true);

-- A worker can read a job (and its exact address) only once it is theirs.
create policy jobs_read on public.jobs for select to authenticated using (
  (customer_id = auth.uid() and public.is_customer_login()) or worker_id = public.current_worker() or public.is_admin()
);
create policy offers_read on public.job_offers for select to authenticated
  using (worker_id = public.current_worker() or public.is_admin());

-- Live GPS is shared only while the job is active.
create policy tracking_read on public.job_tracking for select to authenticated using (
  public.is_admin() or exists (
    select 1 from public.jobs j where j.id = job_tracking.job_id
      and ((j.customer_id = auth.uid() and public.is_customer_login()) or j.worker_id = public.current_worker())
      and j.status in ('accepted', 'en_route', 'arrived', 'working')
  )
);

create policy messages_read on public.messages for select to authenticated using (
  public.is_admin() or exists (
    select 1 from public.jobs j where j.id = messages.job_id
      and ((j.customer_id = auth.uid() and public.is_customer_login()) or j.worker_id = public.current_worker())
  )
);
create policy messages_send on public.messages for insert to authenticated with check (
  sender_id = auth.uid() and exists (
    select 1 from public.jobs j where j.id = messages.job_id
      and ((j.customer_id = auth.uid() and public.is_customer_login()) or j.worker_id = public.current_worker())
      and j.status in ('accepted', 'en_route', 'arrived', 'working', 'completed')
  )
);

create policy favourites_read on public.favourites for select to authenticated using (
  (customer_id = auth.uid() and public.is_customer_login()) or worker_id = public.current_worker() or public.is_admin()
);
create policy notifications_read on public.notifications for select to authenticated
  using (user_id = auth.uid() and public.is_customer_login());
create policy notifications_mark_read on public.notifications for update to authenticated
  using (user_id = auth.uid() and public.is_customer_login()) with check (user_id = auth.uid());
create policy reports_read on public.reports for select to authenticated
  using ((reporter_id = auth.uid() and public.is_customer_login()) or public.is_admin());
create policy report_messages_read on public.report_messages for select to authenticated using (
  public.is_admin() or exists (select 1 from public.reports r where r.id = report_messages.report_id
                               and r.reporter_id = auth.uid() and public.is_customer_login())
);
create policy report_messages_send on public.report_messages for insert to authenticated with check (
  sender_id = auth.uid() and public.is_customer_login() and (
    public.is_admin() or exists (select 1 from public.reports r where r.id = report_messages.report_id and r.reporter_id = auth.uid())
  )
);

alter publication supabase_realtime add table
  public.jobs, public.job_offers, public.job_tracking, public.messages,
  public.notifications, public.reports, public.report_messages;

-- ---------------------------------------------------------------- storage

insert into storage.buckets (id, name, public) values ('proofs', 'proofs', false), ('reports', 'reports', false)
on conflict (id) do nothing;

-- Proof photos: proofs/<job id>/<file>. Only the assigned worker uploads, while on site.
create policy proofs_upload on storage.objects for insert to authenticated with check (
  bucket_id = 'proofs' and exists (
    select 1 from public.jobs j where j.id::text = (storage.foldername(name))[1]
      and j.worker_id = public.current_worker() and j.status in ('arrived', 'working')
  )
);
create policy proofs_read on storage.objects for select to authenticated using (
  bucket_id = 'proofs' and (public.is_admin() or exists (
    select 1 from public.jobs j where j.id::text = (storage.foldername(name))[1]
      and ((j.customer_id = auth.uid() and public.is_customer_login()) or j.worker_id = public.current_worker())
  ))
);
-- Customer report photos: reports/<customer id>/<file>
create policy report_photos_upload on storage.objects for insert to authenticated with check (
  bucket_id = 'reports' and public.is_customer_login() and (storage.foldername(name))[1] = auth.uid()::text
);
create policy report_photos_read on storage.objects for select to authenticated using (
  bucket_id = 'reports' and ((public.is_customer_login() and (storage.foldername(name))[1] = auth.uid()::text) or public.is_admin())
);

-- ---------------------------------------------------------------- grants

grant usage on schema public to anon, authenticated;
grant select on public.service_categories, public.job_types to anon;
grant select on all tables in schema public to authenticated;
grant insert on public.messages, public.report_messages to authenticated;
grant update (read) on public.notifications to authenticated;
grant usage on all sequences in schema public to authenticated;
grant execute on all functions in schema public to authenticated;
revoke execute on function public.dispatch_job(uuid) from public, anon, authenticated;
revoke execute on function public.notify_user(uuid, text, text, text, uuid) from public, anon, authenticated;
revoke execute on function public.run_maintenance() from public, anon, authenticated;
revoke execute on function public.handle_new_user() from public, anon, authenticated;
revoke execute on function public.handle_user_phone_verified() from public, anon, authenticated;
revoke execute on function public.report_message_before_insert() from public, anon, authenticated;
revoke execute on function public.report_message_after_insert() from public, anon, authenticated;
revoke execute on function public.message_before_insert() from public, anon, authenticated;
revoke execute on function public.message_after_insert() from public, anon, authenticated;

-- ---------------------------------------------------------------- hardening
-- Signed-out callers can't run any app function (every function also checks the caller itself).
revoke execute on all functions in schema public from public, anon;
alter default privileges in schema public revoke execute on functions from public, anon;
alter function public.distance_km(double precision, double precision, double precision, double precision) set search_path = '';
alter function public.rm(numeric) set search_path = '';
alter function public.first_word(text) set search_path = '';
alter function public.require_worker() set search_path = public;
