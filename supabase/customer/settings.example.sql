-- Project-specific settings for the CUSTOMER project. Copy, fill in, run in its SQL Editor.
-- Do not commit the filled-in copy.

insert into private.settings (key, value) values
  ('customer_issuer', 'https://YOUR-CUSTOMER-REF.supabase.co/auth/v1'),   -- this project
  ('worker_issuer',   'https://YOUR-WORKER-REF.supabase.co/auth/v1'),     -- the worker project
  ('worker_url',      'https://YOUR-WORKER-REF.supabase.co'),
  ('worker_anon_key', 'THE-WORKER-PROJECT-ANON-OR-PUBLISHABLE-KEY')
on conflict (key) do update set value = excluded.value;

-- The shared bridge secret (any long random string; the worker project stores only its SHA-256).
select vault.create_secret('THE-SECRET', 'worker_bridge_secret', 'Shared secret for calls to the worker project');
