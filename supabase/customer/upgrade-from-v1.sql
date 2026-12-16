-- One-off: upgrade a customer project that ran the old single-project migrations (v1)
-- to the split design. Nothing is deleted: old tables and their rows move to schema "legacy"
-- (locked from the apps). Old functions are dropped (code only). Run BEFORE
-- migrations/20261213000001_customer_schema.sql. Not needed for a brand-new project.

create schema if not exists legacy;
revoke all on schema legacy from public, anon, authenticated;

drop trigger if exists on_auth_user_created on auth.users;
drop trigger if exists on_auth_user_phone_verified on auth.users;
select cron.unschedule(jobid) from cron.job where jobname = 'tukanggo-maintenance';

drop policy if exists proofs_upload on storage.objects;
drop policy if exists proofs_read on storage.objects;
drop policy if exists report_photos_upload on storage.objects;
drop policy if exists report_photos_read on storage.objects;

-- Old app functions (and the policies/triggers that use them).
do $$
declare r record;
begin
  for r in
    select p.oid::regprocedure as sig
    from pg_proc p join pg_namespace n on n.oid = p.pronamespace
    where n.nspname = 'public' and p.prokind = 'f'
      and not exists (select 1 from pg_depend d where d.objid = p.oid and d.deptype = 'e')
  loop
    execute 'drop function ' || r.sig || ' cascade';
  end loop;
end $$;

-- Keep the old data, out of the apps' reach.
do $$
declare t text;
begin
  foreach t in array array['report_messages', 'reports', 'wallet_entries', 'notifications', 'reviews', 'favourites',
                           'messages', 'job_tracking', 'job_offers', 'jobs', 'job_types', 'worker_locations',
                           'workers', 'service_categories', 'profiles'] loop
    if to_regclass('public.' || t) is not null then
      begin
        execute format('alter publication supabase_realtime drop table public.%I', t);
      exception when others then null;
      end;
      execute format('alter table public.%I set schema legacy', t);
    end if;
  end loop;
end $$;

do $$
declare t text;
begin
  foreach t in array array['user_role', 'job_status', 'offer_status', 'report_status'] loop
    if to_regtype('public.' || t) is not null then
      execute format('alter type public.%I set schema legacy', t);
    end if;
  end loop;
end $$;
