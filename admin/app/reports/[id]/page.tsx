"use client";

import { useParams, useSearchParams } from "next/navigation";
import { Suspense, useCallback, useEffect, useRef, useState } from "react";
import {
  supabase, dbFor, when, ref, tagReports,
  type Job, type Person, type Report, type ReportMessage, type Source,
} from "@/lib/supabase";
import { ReportStatusTag } from "@/components/Tags";
import JobPanel from "@/components/JobPanel";
import { useWorkerAccess, WorkerBanner } from "@/components/WorkerAccess";

export default function ReportDetailPage() {
  return <Suspense fallback={<p className="muted">Loading…</p>}><ReportDetail /></Suspense>;
}

type PersonRow = { id: string; full_name: string; phone: string | null; suspended: boolean };

async function loadPerson(kind: Source, id: string): Promise<Person | null> {
  const { data } = await dbFor(kind).from("profiles").select("id, full_name, phone, suspended").eq("id", id).maybeSingle();
  const p = data as PersonRow | null;
  return p ? { ...p, kind } : null;
}

function ReportDetail() {
  const { id } = useParams<{ id: string }>();
  const src: Source = useSearchParams().get("src") === "worker" ? "worker" : "customer";
  const db = dbFor(src);
  const access = useWorkerAccess();
  const [report, setReport] = useState<Report | null>(null);
  const [missing, setMissing] = useState(false);
  const [reporter, setReporter] = useState<Person | null>(null);
  const [against, setAgainst] = useState<Person | null>(null);
  const [thread, setThread] = useState<ReportMessage[]>([]);
  const [photos, setPhotos] = useState<string[]>([]);
  const [reply, setReply] = useState("");
  const [notes, setNotes] = useState("");
  const [busy, setBusy] = useState(false);
  const bottom = useRef<HTMLDivElement>(null);

  const load = useCallback(async () => {
    const { data } = await db.from("reports").select("*").eq("id", id).maybeSingle();
    if (!data) { setMissing(true); return; }
    setMissing(false);
    const r = tagReports([data], src)[0];
    setReport(r);
    setNotes((n) => n || r.admin_notes || "");

    // The job (if any) is always in the customer project.
    const { data: jd } = r.job_id
      ? await supabase.from("jobs").select("customer_id, customer_name, customer_phone, worker_id, worker_name, worker_phone").eq("id", r.job_id).maybeSingle()
      : { data: null };
    const job = jd as Pick<Job, "customer_id" | "customer_name" | "customer_phone" | "worker_id" | "worker_name" | "worker_phone"> | null;

    // Reporter lives in the report's project. "About" = the other side of the job.
    const rep = await loadPerson(src, r.reporter_id);
    setReporter(rep);
    if (src === "customer") {
      const wid = r.against_user_id ?? job?.worker_id ?? null;
      if (wid) {
        const w = await loadPerson("worker", wid);
        setAgainst(w ?? { id: wid, kind: "worker", full_name: job?.worker_name ?? "Worker", phone: job?.worker_phone ?? null, suspended: null });
      } else setAgainst(null);
    } else if (job) {
      const c = await loadPerson("customer", job.customer_id);
      setAgainst(c ?? { id: job.customer_id, kind: "customer", full_name: job.customer_name || "Customer", phone: job.customer_phone, suspended: null });
    } else setAgainst(null);

    const { data: ms } = await db.from("report_messages").select("*").eq("report_id", id).order("id");
    setThread((ms ?? []) as ReportMessage[]);
    if (r.photo_paths?.length) {
      const { data: urls } = await db.storage.from("reports").createSignedUrls(r.photo_paths, 3600);
      setPhotos((urls ?? []).map((u) => u.signedUrl).filter(Boolean) as string[]);
    } else setPhotos([]);
  }, [id, src, db]);

  useEffect(() => {
    // Worker reports need worker access; wait for the check so we don't subscribe to a project we can't read.
    if (src === "worker" && !access?.ok) return;
    load();
    const ch = db.channel(`report-${src}-${id}`)
      .on("postgres_changes", { event: "INSERT", schema: "public", table: "report_messages", filter: `report_id=eq.${id}` }, load)
      .subscribe();
    return () => { db.removeChannel(ch); };
  }, [id, src, db, load, access]);
  useEffect(() => { bottom.current?.scrollIntoView({ block: "nearest" }); }, [thread.length]);

  const workerNeeded = src === "worker" || against?.kind === "worker";
  if (src === "worker" && access && !access.ok) return <WorkerBanner access={access} />;
  if (missing) return <p className="muted">Report not found in the {src} project.</p>;
  if (!report) return <p className="muted">Loading…</p>;

  async function send() {
    if (!reply.trim()) return;
    setBusy(true);
    const { data: s } = await supabase.auth.getSession();
    const { error } = await db.from("report_messages").insert({ report_id: id, sender_id: s.session!.user.id, body: reply.trim() });
    if (error) alert(error.message); else setReply("");
    await load();
    setBusy(false);
  }
  async function setStatus(status: string) {
    setBusy(true);
    const { error } = await db.rpc("admin_update_report", { p_report: id, p_status: status, p_notes: notes });
    if (error) alert(error.message);
    await load();
    setBusy(false);
  }
  async function suspend(user: Person, on: boolean) {
    if (!confirm(`${on ? "Suspend" : "Reinstate"} ${user.full_name} (${user.kind})? ${on ? "They will be signed out of the app and can't take or book jobs." : ""}`)) return;
    const { error } = await dbFor(user.kind).rpc("admin_set_suspended", { p_user: user.id, p_suspended: on });
    if (error) alert(error.message);
    await load();
  }
  const personLine = (p: Person | null) => p ? `${p.full_name || "—"} (${p.kind}) · ${p.phone ?? "no phone"}` : "—";
  // Suspending needs the profile row (suspended known) in the right project.
  const canSuspend = (p: Person | null): p is Person => !!p && p.suspended !== null;

  return (
    <>
      <div className="row between">
        <div>
          <h1>Report {ref(report.id)} <span className={`tag ${src === "worker" ? "gold" : ""}`}>{src} report</span></h1>
          <p className="sub">{report.category} · sent {when(report.created_at)}</p>
        </div>
        <ReportStatusTag status={report.status} />
      </div>
      {workerNeeded && <WorkerBanner access={access} />}
      <div className="grid cols-2">
        <div className="stack">
          <div className="card stack">
            <h2 style={{ margin: 0 }}>What they said</h2>
            <p style={{ margin: 0, whiteSpace: "pre-wrap" }}>{report.description}</p>
            {photos.length > 0 && (
              <div className="photos">{photos.map((u) => <a key={u} href={u} target="_blank" rel="noreferrer"><img src={u} alt="Photo attached to the report" /></a>)}</div>
            )}
            <dl>
              <dt>From</dt>
              <dd>{reporter ? personLine(reporter) : "?"}{reporter?.suspended && <span className="tag bad" style={{ marginLeft: 6 }}>suspended</span>}</dd>
              <dt>About</dt>
              <dd>{personLine(against)}{against?.suspended && <span className="tag bad" style={{ marginLeft: 6 }}>suspended</span>}</dd>
            </dl>
            <div className="row">
              {canSuspend(against) && <button className={against.suspended ? "" : "danger"} onClick={() => suspend(against, !against.suspended)}>{against.suspended ? "Reinstate" : "Suspend"} {against.full_name.split(" ")[0]}</button>}
              {canSuspend(reporter) && <button onClick={() => suspend(reporter, !reporter.suspended)}>{reporter.suspended ? "Reinstate" : "Suspend"} reporter</button>}
            </div>
          </div>

          <div className="card stack">
            <h2 style={{ margin: 0 }}>Conversation with {reporter?.full_name.split(" ")[0] || "reporter"}</h2>
            <div className="thread">
              {thread.length === 0 && <p className="muted" style={{ margin: 0 }}>No replies yet. Your reply appears in their app and sends them a notification.</p>}
              {thread.map((m) => (
                <div key={m.id} className={`bubble ${m.from_admin ? "me" : ""}`}>
                  <small>{m.from_admin ? "Support" : reporter?.full_name ?? "Reporter"} · {when(m.created_at)}</small>{m.body}
                </div>
              ))}
              <div ref={bottom} />
            </div>
            <textarea rows={3} placeholder="Write a reply…" value={reply} onChange={(e) => setReply(e.target.value)} aria-label="Reply" />
            <div className="row"><button className="primary" disabled={busy || !reply.trim()} onClick={send}>Send reply</button></div>
          </div>
        </div>

        <div className="stack">
          <div className="card stack">
            <h2 style={{ margin: 0 }}>Resolve</h2>
            <textarea rows={3} placeholder="Internal notes (not shown to users)" value={notes} onChange={(e) => setNotes(e.target.value)} aria-label="Internal notes" />
            <div className="row">
              <button disabled={busy} onClick={() => setStatus("in_progress")}>Mark in progress</button>
              <button className="primary" disabled={busy} onClick={() => setStatus("resolved")}>Resolve</button>
              <button disabled={busy} onClick={() => setStatus("dismissed")}>Dismiss</button>
            </div>
            <p className="muted small" style={{ margin: 0 }}>Resolving or dismissing notifies the reporter.</p>
          </div>
          {report.job_id ? <JobPanel jobId={report.job_id} showLink /> : <div className="card muted">Not linked to a job.</div>}
        </div>
      </div>
    </>
  );
}
