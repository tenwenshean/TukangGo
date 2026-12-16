"use client";

import { useCallback, useEffect, useState } from "react";
import Link from "next/link";
import { supabase, workerDb, dbFor, rm, when, type Job, type Message, type Source, type WalletEntry } from "@/lib/supabase";
import { JobStatusTag } from "./Tags";
import { useWorkerAccess, WorkerBanner } from "./WorkerAccess";

type Flags = { suspended: boolean };

/**
 * Everything about one job: people, timeline, proof photo, chat log, payout.
 * Job, chat and proof come from the customer project; wallet entries and worker suspension from the worker project.
 */
export default function JobPanel({ jobId, showLink = false }: { jobId: string; showLink?: boolean }) {
  const access = useWorkerAccess();
  const [job, setJob] = useState<Job | null>(null);
  const [missing, setMissing] = useState(false);
  const [customerFlags, setCustomerFlags] = useState<Flags | null>(null);
  const [workerFlags, setWorkerFlags] = useState<Flags | null>(null);
  const [messages, setMessages] = useState<Message[]>([]);
  const [wallet, setWallet] = useState<WalletEntry[]>([]);
  const [proofUrl, setProofUrl] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const workerOk = !!access?.ok;
  const load = useCallback(async () => {
    const { data: j } = await supabase.from("jobs").select("*").eq("id", jobId).maybeSingle();
    if (!j) { setMissing(true); return; }
    const jb = j as Job;
    setJob(jb);
    const { data: cp } = await supabase.from("profiles").select("suspended").eq("id", jb.customer_id).maybeSingle();
    setCustomerFlags(cp as Flags | null);
    const { data: ms } = await supabase.from("messages").select("*").eq("job_id", jobId).order("id");
    setMessages((ms ?? []) as Message[]);
    if (workerOk) {
      const { data: ws } = await workerDb.from("wallet_entries").select("*").eq("job_id", jobId).order("id");
      setWallet((ws ?? []) as WalletEntry[]);
      if (jb.worker_id) {
        const { data: wp } = await workerDb.from("profiles").select("suspended").eq("id", jb.worker_id).maybeSingle();
        setWorkerFlags(wp as Flags | null);
      }
    }
    if (jb.proof_path) {
      const { data: s } = await supabase.storage.from("proofs").createSignedUrl(jb.proof_path, 3600);
      setProofUrl(s?.signedUrl ?? null);
    }
  }, [jobId, workerOk]);

  useEffect(() => { if (access) load(); }, [load, access]);

  if (missing) return <div className="card muted">Job not found.</div>;
  if (!job) return <div className="card muted">Loading job…</div>;
  const steps: [string, string | null][] = [
    ["Requested", job.created_at], ["Accepted", job.accepted_at], ["On the way", job.en_route_at],
    ["Arrived", job.arrived_at], ["Started", job.started_at], ["Completed (photo proof)", job.completed_at], ["Cancelled", job.cancelled_at],
  ];

  async function setHold(hold: boolean) {
    setBusy(true);
    // Customer project flips jobs.payout_held and updates the worker wallet through its server bridge.
    const { error } = await supabase.rpc("admin_set_payout_hold", { p_job: jobId, p_hold: hold });
    if (error) alert(error.message);
    await load();
    setBusy(false);
  }
  async function suspend(kind: Source, id: string, name: string, on: boolean) {
    if (!confirm(`${on ? "Suspend" : "Reinstate"} ${name} (${kind})? ${on ? "They will be signed out of the app and can't take or book jobs." : ""}`)) return;
    setBusy(true);
    const { error } = await dbFor(kind).rpc("admin_set_suspended", { p_user: id, p_suspended: on });
    if (error) alert(error.message);
    await load();
    setBusy(false);
  }
  const first = (s: string | null) => (s ?? "").split(" ")[0] || "?";
  const nameFor = (m: Message) => (m.sender_role === "worker" ? job.worker_name ?? "Worker" : job.customer_name || "Customer");

  return (
    <div className="card stack">
      <div className="row between">
        <h2 style={{ margin: 0 }}>{job.job_name} · {rm(job.offer_price)}</h2>
        <JobStatusTag status={job.status} />
      </div>
      {showLink && <Link href={`/jobs/${job.id}`} className="small">Open job page →</Link>}
      <dl>
        <dt>Customer</dt>
        <dd>
          {job.customer_name || "—"} · {job.customer_phone ?? "no phone"}{" "}
          {customerFlags?.suspended && <span className="tag bad">suspended</span>}{" "}
          <Link href={`/users?tab=customer&q=${encodeURIComponent(job.customer_name)}`} className="small">profile</Link>
        </dd>
        <dt>Worker</dt>
        <dd>
          {job.worker_id ? <>{job.worker_name ?? "—"} · {job.worker_phone ?? "no phone"}</> : "Not assigned"}{" "}
          {workerFlags?.suspended && <span className="tag bad">suspended</span>}{" "}
          {job.worker_id && <Link href={`/users?tab=worker&q=${encodeURIComponent(job.worker_name ?? "")}`} className="small">profile</Link>}
        </dd>
        <dt>Address</dt><dd>{job.address_full}<br /><span className="muted small">Shown to workers before accepting: {job.area_label}</span></dd>
        <dt>Price range</dt><dd>{rm(job.min_price)} – {rm(job.max_price)}</dd>
        {job.note && (<><dt>Customer note</dt><dd>{job.note}</dd></>)}
      </dl>
      <div className="row">
        {customerFlags && (
          <button className={customerFlags.suspended ? "" : "danger"} disabled={busy}
            onClick={() => suspend("customer", job.customer_id, job.customer_name, !customerFlags.suspended)}>
            {customerFlags.suspended ? "Reinstate" : "Suspend"} customer {first(job.customer_name)}
          </button>
        )}
        {job.worker_id && workerFlags && (
          <button className={workerFlags.suspended ? "" : "danger"} disabled={busy}
            onClick={() => suspend("worker", job.worker_id!, job.worker_name ?? "worker", !workerFlags.suspended)}>
            {workerFlags.suspended ? "Reinstate" : "Suspend"} worker {first(job.worker_name)}
          </button>
        )}
      </div>

      <h2 style={{ marginTop: 8 }}>Timeline</h2>
      <ul className="timeline">
        {steps.filter(([l, t]) => t || l !== "Cancelled").map(([label, t]) => (
          <li key={label} className={t ? "" : "off"}><span>{label}</span><span>{when(t)}</span></li>
        ))}
      </ul>

      <h2 style={{ marginTop: 8 }}>Photo proof</h2>
      {proofUrl ? <div className="photos"><a href={proofUrl} target="_blank" rel="noreferrer"><img src={proofUrl} alt="Photo proof uploaded by the worker" /></a></div>
        : <p className="muted" style={{ margin: 0 }}>No photo yet.</p>}

      <h2 style={{ marginTop: 8 }}>Worker payout {job.payout_held && <span className="tag gold">held</span>}</h2>
      {access && !access.ok ? <WorkerBanner access={access} /> : wallet.length === 0 ? <p className="muted" style={{ margin: 0 }}>No payout entries yet.</p> : (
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
            <div key={m.id} className={`bubble ${m.sender_role === "worker" ? "me" : ""}`}>
              <small>{nameFor(m)} · {m.sender_role} · {when(m.created_at)}</small>
              {m.body}
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
