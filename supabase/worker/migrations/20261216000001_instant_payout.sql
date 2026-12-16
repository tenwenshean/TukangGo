-- Earnings are available to withdraw as soon as the job is completed (no 24-hour wait).
-- The 10% fee is still recorded as its own ledger line; the wallet shows the net per job.
-- A customer report still freezes it (available -> held) until an admin releases it.

create or replace function public.bridge_credit_job(p_secret text, p_worker uuid, p_job uuid, p_price numeric,
                                                    p_job_name text, p_held boolean)
returns numeric language plpgsql security definer set search_path = public as $$
declare v_fee numeric(10, 2) := round(p_price * 0.10, 2);
        v_status text := case when p_held then 'held' else 'available' end;
begin
  perform private.check_bridge(p_secret);
  if exists (select 1 from public.wallet_entries where job_id = p_job and kind = 'job_earning') then
    return p_price - v_fee; -- already credited
  end if;
  insert into public.wallet_entries (worker_id, job_id, kind, amount, status, available_at, note) values
    (p_worker, p_job, 'job_earning', p_price, v_status, now(), p_job_name),
    (p_worker, p_job, 'platform_fee', -v_fee, v_status, now(), p_job_name);
  perform public.notify_user(p_worker, 'earning', public.rm(p_price - v_fee) || ' added to your wallet',
    'Available to withdraw now.', p_job);
  return p_price - v_fee;
end $$;

revoke execute on function public.bridge_credit_job(text, uuid, uuid, numeric, text, boolean) from public, authenticated;
grant execute on function public.bridge_credit_job(text, uuid, uuid, numeric, text, boolean) to anon;
