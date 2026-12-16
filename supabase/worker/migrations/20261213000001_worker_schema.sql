-- =====================================================================
-- TukangGo WORKER project (its own Supabase project, its own logins).
--
-- Holds only worker accounts and worker-private data:
--   profiles, skills/licences, online status, GPS, wallet, notifications,
--   worker reports. Jobs, offers, tracking, chat and reviews live in the
--   CUSTOMER project (the marketplace), which trusts this project's logins.
--
-- The customer project talks to this one through the bridge_* functions
-- at the bottom, protected by a shared secret (see worker_settings.sql).
-- Run after creating the project:  this file, then worker_settings.sql.
-- =====================================================================

create extension if not exists pgcrypto with schema extensions;
create extension if not exists pg_cron;

create schema if not exists private;
revoke all on schema private from public, anon, authenticated;

-- Project-specific values (customer issuer, bridge secret hash). Filled by worker_settings.sql.
create table private.settings (key text primary key, value text not null);

create type public.report_status as enum ('open', 'in_progress', 'resolved', 'dismissed');

-- Same service ids as the customer project's catalogue (used to validate worker skills).
create table public.service_categories (
  id text primary key,
  name text not null,
  sort int not null default 0
);
insert into public.service_categories (id, name, sort) values
  ('plumb', 'Plumbing', 1), ('elec', 'Electrical', 2), ('clean', 'Cleaning', 3), ('move', 'Moving', 4),
  ('ac', 'Aircon', 5), ('handy', 'Handyman', 6), ('reno', 'Renovation', 7), ('paint', 'Painting', 8);

-- Every login in this project is a worker.
create table public.profiles (
  id uuid primary key references auth.users (id) on delete cascade,
  role text not null default 'worker' check (role = 'worker'),
  full_name text not null default '',
  phone text,
  phone_verified boolean not null default false,
  suspended boolean not null default false,
  created_at timestamptz not null default now()
);

create table public.workers (
  id uuid primary key references public.profiles (id) on delete cascade,
  categories text[] not null default '{}',
  licences text[] not null default '{}', -- granted by an admin after checking documents
  online boolean not null default false
);

create table public.worker_locations (
  worker_id uuid primary key references public.workers (id) on delete cascade,
  lat double precision not null,
  lng double precision not null,
  updated_at timestamptz not null default now()
);

-- Ledger. job_id refers to a job in the customer project.
create table public.wallet_entries (
  id bigint generated always as identity primary key,
  worker_id uuid not null references public.workers (id) on delete cascade,
  job_id uuid,
  kind text not null check (kind in ('job_earning', 'platform_fee', 'payout', 'adjustment')),
  amount numeric(10, 2) not null,
  status text not null check (status in ('pending', 'available', 'held', 'paid')),
  available_at timestamptz not null default now(),
  note text,
  created_at timestamptz not null default now()
);
create index wallet_worker_idx on public.wallet_entries (worker_id, created_at desc);
create index wallet_job_idx on public.wallet_entries (job_id);

create table public.notifications (
  id bigint generated always as identity primary key,
  user_id uuid not null references public.profiles (id) on delete cascade,
  kind text not null,
  title text not null,
  body text not null default '',
  job_id uuid,
  read boolean not null default false,
  created_at timestamptz not null default now()
);
create index notifications_user_idx on public.notifications (user_id, id desc);

-- Reports raised by workers (customer reports live in the customer project).
create table public.reports (
  id uuid primary key default gen_random_uuid(),
  reporter_id uuid not null references public.profiles (id),
  reporter_role text not null default 'worker',
  job_id uuid,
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

create table public.report_messages (
  id bigint generated always as identity primary key,
  report_id uuid not null references public.reports (id) on delete cascade,
  sender_id uuid not null,
  from_admin boolean not null default false,
  body text not null check (length(body) between 1 and 4000),
  created_at timestamptz not null default now()
);
create index report_messages_report_idx on public.report_messages (report_id, id);

-- Admins sign in to the CUSTOMER project; their customer-project user ids are listed here.
create table public.admins (id uuid primary key, note text);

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

create or replace function private.setting(k text) returns text
language sql stable security definer set search_path = '' as $$
  select value from private.settings where key = k
$$;

-- Admin = a customer-project login whose id is in public.admins (this project trusts that issuer).
create or replace function public.is_admin() returns boolean
language sql stable security definer set search_path = public as $$
  select coalesce(auth.jwt() ->> 'iss', '') = private.setting('customer_issuer')
     and exists (select 1 from public.admins where id = auth.uid())
$$;

-- The signed-in worker, verified and not suspended; raises otherwise.
create or replace function public.require_worker() returns public.profiles
language plpgsql stable security definer set search_path = public as $$
declare p public.profiles;
begin
  select * into p from public.profiles where id = auth.uid();
  if not found then raise exception 'Please sign in with a worker account'; end if;
  if p.suspended then raise exception 'Your account is suspended'; end if;
  if not p.phone_verified then raise exception 'Please verify your phone number first'; end if;
  return p;
end $$;

create or replace function public.notify_user(p_user uuid, p_kind text, p_title text, p_body text, p_job uuid default null)
returns void language sql security definer set search_path = public as $$
  insert into public.notifications (user_id, kind, title, body, job_id)
  select p_user, p_kind, p_title, coalesce(p_body, ''), p_job
  where exists (select 1 from public.profiles where id = p_user)
$$;

-- ---------------------------------------------------------------- sign-up & phone

create or replace function public.handle_new_user() returns trigger
language plpgsql security definer set search_path = public as $$
declare v_cats text[];
begin
  insert into public.profiles (id, full_name, phone)
  values (new.id,
          coalesce(new.raw_user_meta_data ->> 'full_name', new.raw_user_meta_data ->> 'name', ''),
          new.raw_user_meta_data ->> 'phone');
  -- Email sign-up sends the chosen skills; Google sign-up picks them on the next screen.
  select coalesce(array_agg(x), '{}') into v_cats
  from jsonb_array_elements_text(coalesce(new.raw_user_meta_data -> 'categories', '[]'::jsonb)) as x
  where x in (select id from public.service_categories);
  insert into public.workers (id, categories) values (new.id, v_cats);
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

-- ---------------------------------------------------------------- worker actions

create or replace function public.update_my_profile(p_full_name text, p_phone text)
returns void language plpgsql security definer set search_path = public as $$
begin
  update public.profiles set full_name = coalesce(nullif(trim(p_full_name), ''), full_name) where id = auth.uid();
end $$;

-- Skills: set after Google sign-up (or changed later).
create or replace function public.set_my_categories(p_categories text[]) returns void
language plpgsql security definer set search_path = public as $$
declare v_cats text[];
begin
  if not exists (select 1 from public.profiles where id = auth.uid()) then raise exception 'Please sign in'; end if;
  select coalesce(array_agg(x), '{}') into v_cats from unnest(coalesce(p_categories, '{}')) as x
  where x in (select id from public.service_categories);
  if cardinality(v_cats) = 0 then raise exception 'Pick at least one type of work'; end if;
  update public.workers set categories = v_cats where id = auth.uid();
end $$;

create or replace function public.set_online(p_online boolean) returns void
language plpgsql security definer set search_path = public as $$
begin
  perform public.require_worker();
  update public.workers set online = p_online where id = auth.uid();
end $$;

-- GPS used to find nearby workers. Live tracking during a job is sent to the customer project.
create or replace function public.update_my_location(p_lat double precision, p_lng double precision)
returns void language plpgsql security definer set search_path = public as $$
begin
  if not exists (select 1 from public.workers where id = auth.uid()) then return; end if;
  insert into public.worker_locations (worker_id, lat, lng, updated_at)
  values (auth.uid(), p_lat, p_lng, now())
  on conflict (worker_id) do update set lat = excluded.lat, lng = excluded.lng, updated_at = now();
end $$;

create or replace function public.wallet_summary()
returns table (pending numeric, available numeric, held numeric, paid numeric)
language sql stable security definer set search_path = public as $$
  select coalesce(sum(amount) filter (where status = 'pending'), 0),
         coalesce(sum(amount) filter (where status = 'available'), 0),
         coalesce(sum(amount) filter (where status = 'held'), 0),
         coalesce(-sum(amount) filter (where status = 'paid' and kind = 'payout'), 0)
  from public.wallet_entries where worker_id = auth.uid()
$$;

-- ---------------------------------------------------------------- reports (worker side)

create or replace function public.create_report(p_job uuid, p_category text, p_description text, p_photo_paths text[])
returns uuid language plpgsql security definer set search_path = public as $$
declare v_id uuid;
begin
  if not exists (select 1 from public.profiles where id = auth.uid()) then raise exception 'Please sign in'; end if;
  if exists (select 1 from unnest(coalesce(p_photo_paths, '{}')) as ph where ph not like auth.uid()::text || '/%') then
    raise exception 'Invalid photo';
  end if;
  insert into public.reports (reporter_id, job_id, category, description, photo_paths)
  values (auth.uid(), p_job, p_category, trim(p_description), coalesce(p_photo_paths, '{}'))
  returning id into v_id;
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
    update public.reports set updated_at = now() where id = r.id;
  end if;
  return new;
end $$;
create trigger report_message_notify after insert on public.report_messages
  for each row execute function public.report_message_after_insert();

-- ---------------------------------------------------------------- admin (customer-project admins)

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
  update public.profiles set suspended = p_suspended where id = p_user;
  if p_suspended then update public.workers set online = false where id = p_user; end if;
end $$;

create or replace function public.admin_set_licences(p_worker uuid, p_licences text[])
returns void language plpgsql security definer set search_path = public as $$
begin
  if not public.is_admin() then raise exception 'Admins only'; end if;
  update public.workers set licences = coalesce(p_licences, '{}') where id = p_worker;
end $$;

create or replace function private.set_payout_hold(p_job uuid, p_hold boolean) returns void
language plpgsql security definer set search_path = public as $$
begin
  if p_hold then
    update public.wallet_entries set status = 'held' where job_id = p_job and status in ('pending', 'available');
  else
    update public.wallet_entries set status = case when available_at <= now() then 'available' else 'pending' end
     where job_id = p_job and status = 'held';
  end if;
end $$;

-- ---------------------------------------------------------------- bridge (called by the customer project)
-- Callable with this project's public key, but every call must carry the shared secret.

create or replace function private.check_bridge(p_secret text) returns void
language plpgsql stable security definer set search_path = '' as $$
begin
  if p_secret is null or encode(extensions.digest(p_secret, 'sha256'), 'hex') is distinct from private.setting('bridge_secret_sha256') then
    raise exception 'bridge: not allowed';
  end if;
end $$;

-- Online, verified, nearby workers who do the job (favourites are kept even if further away).
create or replace function public.bridge_nearby_workers(
  p_secret text, p_lat double precision, p_lng double precision, p_category text, p_licence text,
  p_favourites uuid[], p_exclude uuid[], p_radius_km double precision default 20, p_limit int default 10)
returns table (worker_id uuid, distance_km double precision, favourite boolean)
language plpgsql stable security definer set search_path = public as $$
begin
  perform private.check_bridge(p_secret);
  return query
  select c.id, round(c.d::numeric, 1)::double precision, c.fav
  from (
    select w.id, public.distance_km(p_lat, p_lng, l.lat, l.lng) as d,
           w.id = any (coalesce(p_favourites, '{}')) as fav
    from public.workers w
    join public.worker_locations l on l.worker_id = w.id
    join public.profiles p on p.id = w.id
    where w.online and not p.suspended and p.phone_verified
      and p_category = any (w.categories)
      and (p_licence is null or p_licence = any (w.licences))
      and l.updated_at > now() - interval '15 minutes'
      and not (w.id = any (coalesce(p_exclude, '{}')))
  ) c
  where c.d <= p_radius_km or c.fav
  order by c.fav desc, c.d asc
  limit p_limit;
end $$;

-- What the marketplace needs to know about one worker (and to show the customer once matched).
create or replace function public.bridge_worker_card(p_secret text, p_worker uuid)
returns table (id uuid, full_name text, phone text, phone_verified boolean, suspended boolean, categories text[])
language plpgsql stable security definer set search_path = public as $$
begin
  perform private.check_bridge(p_secret);
  return query
  select p.id, p.full_name, p.phone, p.phone_verified, p.suspended, w.categories
  from public.profiles p join public.workers w on w.id = p.id where p.id = p_worker;
end $$;

-- Public bits of several workers (for a customer's favourites list).
create or replace function public.bridge_workers_public(p_secret text, p_workers uuid[])
returns table (id uuid, full_name text, categories text[], online boolean, suspended boolean)
language plpgsql stable security definer set search_path = public as $$
begin
  perform private.check_bridge(p_secret);
  return query
  select p.id, p.full_name, w.categories, w.online, p.suspended
  from public.profiles p join public.workers w on w.id = p.id where p.id = any (coalesce(p_workers, '{}'));
end $$;

create or replace function public.bridge_notify(p_secret text, p_worker uuid, p_kind text, p_title text, p_body text, p_job uuid)
returns void language plpgsql security definer set search_path = public as $$
begin
  perform private.check_bridge(p_secret);
  perform public.notify_user(p_worker, p_kind, p_title, p_body, p_job);
end $$;

-- Job completed in the marketplace: credit price minus fee as pending (released after 24 h).
create or replace function public.bridge_credit_job(p_secret text, p_worker uuid, p_job uuid, p_price numeric,
                                                    p_job_name text, p_held boolean)
returns numeric language plpgsql security definer set search_path = public as $$
declare v_fee numeric(10, 2) := round(p_price * 0.10, 2);
        v_status text := case when p_held then 'held' else 'pending' end;
begin
  perform private.check_bridge(p_secret);
  if exists (select 1 from public.wallet_entries where job_id = p_job and kind = 'job_earning') then
    return p_price - v_fee; -- already credited
  end if;
  insert into public.wallet_entries (worker_id, job_id, kind, amount, status, available_at, note) values
    (p_worker, p_job, 'job_earning', p_price, v_status, now() + interval '24 hours', p_job_name),
    (p_worker, p_job, 'platform_fee', -v_fee, v_status, now() + interval '24 hours', 'TukangGo fee (10%)');
  perform public.notify_user(p_worker, 'earning', public.rm(p_price - v_fee) || ' added to your wallet',
    'You can withdraw it in 24 hours unless the customer reports a problem.', p_job);
  return p_price - v_fee;
end $$;

create or replace function public.bridge_set_payout_hold(p_secret text, p_job uuid, p_hold boolean)
returns void language plpgsql security definer set search_path = public as $$
begin
  perform private.check_bridge(p_secret);
  perform private.set_payout_hold(p_job, p_hold);
end $$;

-- ---------------------------------------------------------------- housekeeping

create or replace function private.release_wallet() returns void
language sql security definer set search_path = public as $$
  update public.wallet_entries set status = 'available' where status = 'pending' and available_at <= now();
$$;
select cron.schedule('tukanggo-worker-wallet', '* * * * *', $$select private.release_wallet()$$);

-- ---------------------------------------------------------------- row level security

alter table public.service_categories enable row level security;
alter table public.profiles enable row level security;
alter table public.workers enable row level security;
alter table public.worker_locations enable row level security;
alter table public.wallet_entries enable row level security;
alter table public.notifications enable row level security;
alter table public.reports enable row level security;
alter table public.report_messages enable row level security;
alter table public.admins enable row level security;

create policy categories_read on public.service_categories for select to anon, authenticated using (true);
create policy profiles_read on public.profiles for select to authenticated using (id = auth.uid() or public.is_admin());
create policy workers_read on public.workers for select to authenticated using (id = auth.uid() or public.is_admin());
create policy locations_read on public.worker_locations for select to authenticated using (worker_id = auth.uid() or public.is_admin());
create policy wallet_read on public.wallet_entries for select to authenticated using (worker_id = auth.uid() or public.is_admin());
create policy notifications_read on public.notifications for select to authenticated using (user_id = auth.uid());
create policy notifications_mark_read on public.notifications for update to authenticated
  using (user_id = auth.uid()) with check (user_id = auth.uid());
create policy reports_read on public.reports for select to authenticated using (reporter_id = auth.uid() or public.is_admin());
create policy report_messages_read on public.report_messages for select to authenticated using (
  public.is_admin() or exists (select 1 from public.reports r where r.id = report_messages.report_id and r.reporter_id = auth.uid())
);
create policy report_messages_send on public.report_messages for insert to authenticated with check (
  sender_id = auth.uid() and (
    public.is_admin() or exists (select 1 from public.reports r where r.id = report_messages.report_id and r.reporter_id = auth.uid())
  )
);
create policy admins_read on public.admins for select to authenticated using (public.is_admin());

alter publication supabase_realtime add table public.notifications, public.reports, public.report_messages;

-- Worker report photos: reports/<worker id>/<file>
insert into storage.buckets (id, name, public) values ('reports', 'reports', false) on conflict (id) do nothing;
create policy report_photos_upload on storage.objects for insert to authenticated with check (
  bucket_id = 'reports' and (storage.foldername(name))[1] = auth.uid()::text
);
create policy report_photos_read on storage.objects for select to authenticated using (
  bucket_id = 'reports' and ((storage.foldername(name))[1] = auth.uid()::text or public.is_admin())
);

-- ---------------------------------------------------------------- grants

grant usage on schema public to anon, authenticated;
grant select on public.service_categories to anon;
grant select on all tables in schema public to authenticated;
grant insert on public.report_messages to authenticated;
grant update (read) on public.notifications to authenticated;
grant usage on all sequences in schema public to authenticated;
grant execute on all functions in schema public to authenticated;
-- Bridge functions check the shared secret themselves; the customer project calls them with the public key.
grant execute on function public.bridge_nearby_workers(text, double precision, double precision, text, text, uuid[], uuid[], double precision, int),
                          public.bridge_worker_card(text, uuid),
                          public.bridge_workers_public(text, uuid[]),
                          public.bridge_notify(text, uuid, text, text, text, uuid),
                          public.bridge_credit_job(text, uuid, uuid, numeric, text, boolean),
                          public.bridge_set_payout_hold(text, uuid, boolean)
  to anon;
revoke execute on function public.notify_user(uuid, text, text, text, uuid) from public, anon, authenticated;
revoke execute on function public.handle_new_user() from public, anon, authenticated;
revoke execute on function public.handle_user_phone_verified() from public, anon, authenticated;
revoke execute on function public.report_message_before_insert() from public, anon, authenticated;
revoke execute on function public.report_message_after_insert() from public, anon, authenticated;

-- ---------------------------------------------------------------- hardening
-- Signed-out callers can only reach the bridge_* functions (they check the shared secret),
-- and signed-in workers can't call the bridge at all.
revoke execute on all functions in schema public from public, anon;
alter default privileges in schema public revoke execute on functions from public, anon;
grant execute on function public.bridge_nearby_workers(text, double precision, double precision, text, text, uuid[], uuid[], double precision, int),
                          public.bridge_worker_card(text, uuid),
                          public.bridge_workers_public(text, uuid[]),
                          public.bridge_notify(text, uuid, text, text, text, uuid),
                          public.bridge_credit_job(text, uuid, uuid, numeric, text, boolean),
                          public.bridge_set_payout_hold(text, uuid, boolean)
  to anon;
revoke execute on function public.bridge_nearby_workers(text, double precision, double precision, text, text, uuid[], uuid[], double precision, int),
                           public.bridge_worker_card(text, uuid),
                           public.bridge_workers_public(text, uuid[]),
                           public.bridge_notify(text, uuid, text, text, text, uuid),
                           public.bridge_credit_job(text, uuid, uuid, numeric, text, boolean),
                           public.bridge_set_payout_hold(text, uuid, boolean)
  from authenticated;
alter function public.distance_km(double precision, double precision, double precision, double precision) set search_path = '';
alter function public.rm(numeric) set search_path = '';
