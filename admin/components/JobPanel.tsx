"use client";

import { useCallback, useEffect, useState } from "react";
import Link from "next/link";
import { supabase, rm, when, type Job, type Message, type Profile, type WalletEntry } from "@/lib/supabase";
import { JobStatusTag } from "./Tags";

/** Everything about one job: people, timeline, proof photo, chat log, payout. */
export default function JobPanel({ jobId, showLink = false }: { jobId: string; showLink?: boolean }) {
  const [job, setJob] = useState<Job | null>(null);
  const [people, setPeople] = useState<Record<string, Profile>>({});
  const [messages, setMessages] = useState<Message[]>([]);
  const [wallet, setWallet] = useState<WalletEntry[]>([]);
  const [proofUrl, setProofUrl] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const load = useCallback(async () => {
    const { data: j } = await supabase.from("jobs").select("*").eq("id", jobId).single();
    if (!j) return;
    setJob(j as Job);
    const ids = [j.customer_id, j.worker_id].filter(Boolean);
    const { data: ps } = await supabase.from("profiles").select("*").in("id", ids);
    setPeople(Object.fromEntries((ps ?? []).map((p) => [p.id, p as Profile])));
    const { data: ms } = await supabase.from("messages").select("*").eq("job_id", jobId).order("id");
    setMessages((ms ?? []) as Message[]);
    const { data: ws } = await supabase.from("wallet_entries").select("*").eq("job_id", jobId).order("id");
    setWallet((ws ?? []) as WalletEntry[]);
    if (j.proof_path) {
      const { data: s } = await supabase.storage.from("proofs").createSignedUrl(j.proof_path, 3600);
      setProofUrl(s?.signedUrl ?? null);
    }
  }, [jobId]);

  useEffect(() => { load(); }, [load]);

  if (!job) return <div className="card muted">Loading job…</div>;
  const customer = people[job.customer_id];
  const worker = job.worker_id ? people[job.worker_id] : undefined;
  const steps: [string, string | null][] = [
    ["Requested", job.created_at], ["Accepted", job.accepted_at], ["On the way", job.en_route_at],
    ["Arrived", job.arrived_at], ["Started", job.started_at], ["Completed (photo proof)", job.completed_at], ["Cancelled", job.cancelled_at],
  ];

  async function setHold(hold: boolean) {
    setBusy(true);
    const { error } = await supabase.rpc("admin_set_payout_hold", { p_job: jobId, p_hold: hold });
    if (error) alert(error.message);
    await load();
    setBusy(false);
  }

  return (
    <div className="card stack">
      <div className="row between">
        <h2 style={{ margin: 0 }}>{job.job_name} · {rm(job.offer_price)}</h2>
        <JobStatusTag status={job.status} />
      </div>
      {showLink && <Link href={`/jobs/${job.id}`} className="small">Open job page →</Link>}
      <dl>
        <dt>Customer</dt><dd>{customer ? `${customer.full_name} · ${customer.phone ?? "no phone"}` : "—"} {customer && <Link href={`/users?q=${encodeURIComponent(customer.full_name)}`} className="small">profile</Link>}</dd>
        <dt>Worker</dt><dd>{worker ? `${worker.full_name} · ${worker.phone ?? "no phone"}` : "Not assigned"} {worker && <Link href={`/users?q=${encodeURIComponent(worker.full_name)}`} className="small">profile</Link>}</dd>
        <dt>Address</dt><dd>{job.address_full}<br /><span className="muted small">Shown to workers before accepting: {job.area_label}</span></dd>
        <dt>Price range</dt><dd>{rm(job.min_price)} – {rm(job.max_price)}</dd>
        {job.note && (<><dt>Customer note</dt><dd>{job.note}</dd></>)}
      </dl>

      <h2 style={{ marginTop: 8 }}>Timeline</h2>
      <ul className="timeline">
        {steps.filter(([l, t]) => t || l !== "Cancelled").map(([label, t]) => (
          <li key={label} className={t ? "" : "off"}><span>{label}</span><span>{when(t)}</span></li>
        ))}
      </ul>

      <h2 style={{ marginTop: 8 }}>Photo proof</h2>
      {proofUrl ? <div className="photos"><a href={proofUrl} target="_blank" rel="noreferrer"><img src={proofUrl} alt="Photo proof uploaded by the worker" /></a></div>
        : <p className="muted" style={{ margin: 0 }}>No photo yet.</p>}

      <h2 style={{ marginTop: 8 }}>Worker payout</h2>
      {wallet.length === 0 ? <p className="muted" style={{ margin: 0 }}>No payout entries yet.</p> : (
        <table><tbody>
          {wallet.map((w) => (
            <tr key={w.id}><td>{w.note ?? w.kind}</td><td>{rm(w.amount)}</td><td><span className={`tag ${w.status === "held" ? "gold" : w.status === "available" ? "ok" : ""}`}>{w.status}</span></td><td className="muted small">available {when(w.available_at)}</td></tr>
          ))}
        </tbody></table>
      )}
      {job.status === "completed" && (
        <div className="row">
          {job.payout_held
            ? <button disabled={busy} onClick={() => setHold(false)}>Release payout</button>
            : <button className="danger" disabled={busy} onClick={() => setHold(true)}>Hold payout</button>}
        </div>
      )}

      <h2 style={{ marginTop: 8 }}>Chat log ({messages.length})</h2>
      {messages.length === 0 ? <p className="muted" style={{ margin: 0 }}>No messages.</p> : (
        <div className="thread">
          {messages.map((m) => (
            <div key={m.id} className={`bubble ${m.sender_id === job.worker_id ? "me" : ""}`}>
              <small>{people[m.sender_id]?.full_name ?? "?"} · {m.sender_id === job.worker_id ? "worker" : "customer"} · {when(m.created_at)}</small>
              {m.body}
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
