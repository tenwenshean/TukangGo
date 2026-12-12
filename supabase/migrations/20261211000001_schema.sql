-- TukangGo schema: tables shared by the customer app, worker app and admin site.

create type public.user_role as enum ('customer', 'worker', 'admin');
create type public.job_status as enum (
  'searching',  -- offers going out to workers
  'no_match',   -- nobody accepted in time; customer is nudged to raise the offer
  'accepted',   -- worker accepted; full address + live GPS unlocked for that worker
  'en_route',   -- worker is on the way
  'arrived',    -- worker swiped "arrived"
  'working',
  'completed',  -- photo proof uploaded, earnings credited
  'cancelled'
);
create type public.offer_status as enum ('pending', 'accepted', 'declined', 'expired', 'taken');
create type public.report_status as enum ('open', 'in_progress', 'resolved', 'dismissed');

-- One row per auth user. Role decides which app may sign in.
create table public.profiles (
  id uuid primary key references auth.users (id) on delete cascade,
  role public.user_role not null default 'customer',
  full_name text not null default '',
  phone text,
  suspended boolean not null default false,
  created_at timestamptz not null default now()
);

create table public.service_categories (
  id text primary key,
  name text not null,
  icon text not null,
  sort int not null default 0
);

-- Price range per job: customers offer a price inside [min_price, max_price].
create table public.job_types (
  id serial primary key,
  category_id text not null references public.service_categories (id),
  name text not null,
  min_price numeric(10, 2) not null,
  max_price numeric(10, 2) not null,
  requires_licence text,          -- null = any approved worker in the category
  active boolean not null default true,
  check (min_price > 0 and max_price >= min_price)
);

-- Public worker profile (no location here; see worker_locations).
create table public.workers (
  id uuid primary key references public.profiles (id) on delete cascade,
  categories text[] not null default '{}',
  licences text[] not null default '{}', -- granted by admin after checking documents
  online boolean not null default false,
  rating numeric(3, 2) not null default 0,
  rating_count int not null default 0,
  jobs_done int not null default 0
);

-- Private: only the worker and admins can read this.
create table public.worker_locations (
  worker_id uuid primary key references public.workers (id) on delete cascade,
  lat double precision not null,
  lng double precision not null,
  updated_at timestamptz not null default now()
);

create table public.jobs (
  id uuid primary key default gen_random_uuid(),
  customer_id uuid not null references public.profiles (id),
  worker_id uuid references public.profiles (id),
  job_type_id int not null references public.job_types (id),
  job_name text not null,
  category_id text not null,
  requires_licence text,
  min_price numeric(10, 2) not null,
  max_price numeric(10, 2) not null,
  offer_price numeric(10, 2) not null,
  note text,
  -- Exact location. Workers can only read this row after they accept the job.
  address_full text not null,
  area_label text not null,
  lat double precision not null,
  lng double precision not null,
  preferred_worker_id uuid references public.profiles (id),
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
  worker_id uuid not null references public.workers (id) on delete cascade,
  priority boolean not null default false,  -- favourited / requested worker
  distance_km double precision not null,
  visible_at timestamptz not null default now(),
  expires_at timestamptz not null,
  status public.offer_status not null default 'pending',
  created_at timestamptz not null default now(),
  unique (job_id, worker_id)
);
create index job_offers_worker_idx on public.job_offers (worker_id, status);

-- Live positions of both sides while a job is active.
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
  sender_id uuid not null references public.profiles (id),
  body text not null check (length(body) between 1 and 2000),
  created_at timestamptz not null default now()
);
create index messages_job_idx on public.messages (job_id, id);

create table public.favourites (
  customer_id uuid not null references public.profiles (id) on delete cascade,
  worker_id uuid not null references public.workers (id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (customer_id, worker_id)
);
create index favourites_worker_idx on public.favourites (worker_id);

create table public.reviews (
  job_id uuid primary key references public.jobs (id) on delete cascade,
  customer_id uuid not null references public.profiles (id),
  worker_id uuid not null references public.workers (id),
  rating int not null check (rating between 1 and 5),
  endorsements text[] not null default '{}',
  comment text,
  created_at timestamptz not null default now()
);

-- Every row here becomes a phone notification in the app it belongs to.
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

-- Worker wallet as a ledger. Real money movement (Stripe) is added later.
create table public.wallet_entries (
  id bigint generated always as identity primary key,
  worker_id uuid not null references public.workers (id) on delete cascade,
  job_id uuid references public.jobs (id),
  kind text not null check (kind in ('job_earning', 'platform_fee', 'payout', 'adjustment')),
  amount numeric(10, 2) not null,
  status text not null check (status in ('pending', 'available', 'held', 'paid')),
  available_at timestamptz not null default now(),
  note text,
  created_at timestamptz not null default now()
);
create index wallet_worker_idx on public.wallet_entries (worker_id, created_at desc);

create table public.reports (
  id uuid primary key default gen_random_uuid(),
  reporter_id uuid not null references public.profiles (id),
  reporter_role public.user_role not null,
  job_id uuid references public.jobs (id),
  against_user_id uuid references public.profiles (id),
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
