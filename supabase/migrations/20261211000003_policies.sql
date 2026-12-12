-- Row Level Security. The apps talk to the database directly, so these rules
-- are what keeps one user from reading another user's data.
-- Writes to jobs, offers, wallets etc. happen only inside the functions in the previous file.

alter table public.profiles enable row level security;
alter table public.service_categories enable row level security;
alter table public.job_types enable row level security;
alter table public.workers enable row level security;
alter table public.worker_locations enable row level security;
alter table public.jobs enable row level security;
alter table public.job_offers enable row level security;
alter table public.job_tracking enable row level security;
alter table public.messages enable row level security;
alter table public.favourites enable row level security;
alter table public.reviews enable row level security;
alter table public.notifications enable row level security;
alter table public.wallet_entries enable row level security;
alter table public.reports enable row level security;
alter table public.report_messages enable row level security;

-- Profiles: yourself, admins, and the other person on a job you share.
create policy profiles_read on public.profiles for select to authenticated using (
  id = auth.uid() or public.is_admin() or exists (
    select 1 from public.jobs j
    where (j.customer_id = profiles.id and j.worker_id = auth.uid())
       or (j.worker_id = profiles.id and j.customer_id = auth.uid())
  )
);

create policy categories_read on public.service_categories for select to anon, authenticated using (true);
create policy job_types_read on public.job_types for select to anon, authenticated using (true);
create policy workers_read on public.workers for select to authenticated using (true);
create policy reviews_read on public.reviews for select to authenticated using (true);

create policy worker_locations_read on public.worker_locations for select to authenticated
  using (worker_id = auth.uid() or public.is_admin());

-- Jobs: a worker can only read a job (and its exact address) once it is theirs.
create policy jobs_read on public.jobs for select to authenticated
  using (customer_id = auth.uid() or worker_id = auth.uid() or public.is_admin());

create policy offers_read on public.job_offers for select to authenticated
  using (worker_id = auth.uid() or public.is_admin());

-- Live GPS is shared only while the job is active.
create policy tracking_read on public.job_tracking for select to authenticated using (
  public.is_admin() or exists (
    select 1 from public.jobs j where j.id = job_tracking.job_id
      and (j.customer_id = auth.uid() or j.worker_id = auth.uid())
      and j.status in ('accepted', 'en_route', 'arrived', 'working')
  )
);

create policy messages_read on public.messages for select to authenticated using (
  public.is_admin() or exists (
    select 1 from public.jobs j where j.id = messages.job_id
      and (j.customer_id = auth.uid() or j.worker_id = auth.uid())
  )
);
create policy messages_send on public.messages for insert to authenticated with check (
  sender_id = auth.uid() and exists (
    select 1 from public.jobs j where j.id = messages.job_id
      and (j.customer_id = auth.uid() or j.worker_id = auth.uid())
      and j.status in ('accepted', 'en_route', 'arrived', 'working', 'completed')
  )
);

create policy favourites_read on public.favourites for select to authenticated
  using (customer_id = auth.uid() or worker_id = auth.uid() or public.is_admin());

create policy notifications_read on public.notifications for select to authenticated
  using (user_id = auth.uid());
create policy notifications_mark_read on public.notifications for update to authenticated
  using (user_id = auth.uid()) with check (user_id = auth.uid());

create policy wallet_read on public.wallet_entries for select to authenticated
  using (worker_id = auth.uid() or public.is_admin());

create policy reports_read on public.reports for select to authenticated
  using (reporter_id = auth.uid() or public.is_admin());

create policy report_messages_read on public.report_messages for select to authenticated using (
  public.is_admin() or exists (select 1 from public.reports r where r.id = report_messages.report_id and r.reporter_id = auth.uid())
);
create policy report_messages_send on public.report_messages for insert to authenticated with check (
  sender_id = auth.uid() and (
    public.is_admin() or exists (select 1 from public.reports r where r.id = report_messages.report_id and r.reporter_id = auth.uid())
  )
);

-- Realtime: the apps listen for changes on these tables (RLS still applies).
alter publication supabase_realtime add table
  public.jobs, public.job_offers, public.job_tracking, public.messages,
  public.notifications, public.reports, public.report_messages;

-- ---------- storage ----------

insert into storage.buckets (id, name, public) values
  ('proofs', 'proofs', false),
  ('reports', 'reports', false)
on conflict (id) do nothing;

-- Proof photos: proofs/<job id>/<file>. Only the assigned worker uploads, while on site.
create policy proofs_upload on storage.objects for insert to authenticated with check (
  bucket_id = 'proofs' and exists (
    select 1 from public.jobs j where j.id::text = (storage.foldername(name))[1]
      and j.worker_id = auth.uid() and j.status in ('arrived', 'working')
  )
);
create policy proofs_read on storage.objects for select to authenticated using (
  bucket_id = 'proofs' and (public.is_admin() or exists (
    select 1 from public.jobs j where j.id::text = (storage.foldername(name))[1]
      and (j.customer_id = auth.uid() or j.worker_id = auth.uid())
  ))
);

-- Report photos: reports/<user id>/<file>.
create policy report_photos_upload on storage.objects for insert to authenticated with check (
  bucket_id = 'reports' and (storage.foldername(name))[1] = auth.uid()::text
);
create policy report_photos_read on storage.objects for select to authenticated using (
  bucket_id = 'reports' and ((storage.foldername(name))[1] = auth.uid()::text or public.is_admin())
);

-- ---------- explicit grants (RLS above still decides which rows) ----------
grant usage on schema public to anon, authenticated;
grant select on public.service_categories, public.job_types to anon;
grant select on all tables in schema public to authenticated;
grant insert on public.messages, public.report_messages to authenticated;
grant update (read) on public.notifications to authenticated;
grant usage on all sequences in schema public to authenticated;
grant execute on all functions in schema public to authenticated;

-- Internal helpers stay off-limits to the apps.
revoke execute on function public.dispatch_job(uuid) from public, anon, authenticated;
revoke execute on function public.notify_user(uuid, text, text, text, uuid) from public, anon, authenticated;
revoke execute on function public.run_maintenance() from public, anon, authenticated;
revoke execute on function public.handle_new_user() from public, anon, authenticated;
