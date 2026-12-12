-- Runs matching retries, search timeouts (+ nudges) and wallet releases every 30 seconds.
create extension if not exists pg_cron;

select cron.schedule('tukanggo-maintenance', '30 seconds', $$select public.run_maintenance()$$);
