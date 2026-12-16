-- Project-specific settings for the WORKER project. Copy, fill in, run in its SQL Editor.
-- Do not commit the filled-in copy.

insert into private.settings (key, value) values
  -- Issuer of the CUSTOMER project's logins (admins sign in there):
  ('customer_issuer', 'https://YOUR-CUSTOMER-REF.supabase.co/auth/v1'),
  -- SHA-256 (hex) of the shared bridge secret. The customer project stores the secret itself in Vault.
  -- Make one with:  select encode(extensions.digest('THE-SECRET', 'sha256'), 'hex');
  ('bridge_secret_sha256', 'PASTE-SHA256-HEX')
on conflict (key) do update set value = excluded.value;

-- Admins: the customer-project user ids of people who use the admin site.
-- insert into public.admins (id, note) values ('00000000-0000-0000-0000-000000000000', 'me');
