"use client";

import { useParams } from "next/navigation";
import { useCallback, useEffect, useRef, useState } from "react";
import { supabase, when, ref, type Profile, type Report, type ReportMessage } from "@/lib/supabase";
import { ReportStatusTag } from "@/components/Tags";
import JobPanel from "@/components/JobPanel";

export default function ReportDetail() {
  const { id } = useParams<{ id: string }>();
  const [report, setReport] = useState<Report | null>(null);
  const [people, setPeople] = useState<Record<string, Profile>>({});
  const [thread, setThread] = useState<ReportMessage[]>([]);
  const [photos, setPhotos] = useState<string[]>([]);
  const [reply, setReply] = useState("");
  const [notes, setNotes] = useState("");
  const [busy, setBusy] = useState(false);
  const bottom = useRef<HTMLDivElement>(null);

  const load = useCallback(async () => {
    const { data: r } = await supabase.from("reports").select("*").eq("id", id).single();
    if (!r) return;
    setReport(r as Report);
    setNotes((n) => n || r.admin_notes || "");
    const ids = [r.reporter_id, r.against_user_id].filter(Boolean);
    const { data: ps } = await supabase.from("profiles").select("*").in("id", ids);
    setPeople(Object.fromEntries((ps ?? []).map((p) => [p.id, p as Profile])));
    const { data: ms } = await supabase.from("report_messages").select("*").eq("report_id", id).order("id");
    setThread((ms ?? []) as ReportMessage[]);
    if (r.photo_paths?.length) {
      const { data: urls } = await supabase.storage.from("reports").createSignedUrls(r.photo_paths, 3600);
      setPhotos((urls ?? []).map((u) => u.signedUrl).filter(Boolean) as string[]);
    }
  }, [id]);

  useEffect(() => {
    load();
    const ch = supabase.channel(`report-${id}`)
      .on("postgres_changes", { event: "INSERT", schema: "public", table: "report_messages", filter: `report_id=eq.${id}` }, load)
      .subscribe();
    return () => { supabase.removeChannel(ch); };
  }, [id, load]);
  useEffect(() => { bottom.current?.scrollIntoView({ block: "nearest" }); }, [thread.length]);

  if (!report) return <p className="muted">Loading…</p>;
  const reporter = people[report.reporter_id];
  const against = report.against_user_id ? people[report.against_user_id] : undefined;

  async function send() {
    if (!reply.trim()) return;
    setBusy(true);
    const { data: u } = await supabase.auth.getUser();
    const { error } = await supabase.from("report_messages").insert({ report_id: id, sender_id: u.user!.id, body: reply.trim() });
    if (error) alert(error.message); else setReply("");
    await load();
    setBusy(false);
  }
  async function setStatus(status: string) {
    setBusy(true);
    const { error } = await supabase.rpc("admin_update_report", { p_report: id, p_status: status, p_notes: notes });
    if (error) alert(error.message);
    await load();
    setBusy(false);
  }
  async function suspend(user: Profile, on: boolean) {
    if (!confirm(`${on ? "Suspend" : "Reinstate"} ${user.full_name}? ${on ? "They will be signed out of the app and can't take or book jobs." : ""}`)) return;
    const { error } = await supabase.rpc("admin_set_suspended", { p_user: user.id, p_suspended: on });
    if (error) alert(error.message);
    await load();
  }

  return (
    <>
      <div className="row between">
        <div>
          <h1>Report {ref(report.id)}</h1>
          <p className="sub">{report.category} · sent {when(report.created_at)}</p>
        </div>
        <ReportStatusTag status={report.status} />
      </div>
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
              <dd>{reporter ? `${reporter.full_name} (${reporter.role}) · ${reporter.phone ?? "no phone"}` : "?"}{reporter?.suspended && <span className="tag bad" style={{ marginLeft: 6 }}>suspended</span>}</dd>
              <dt>About</dt>
              <dd>{against ? `${against.full_name} (${against.role}) · ${against.phone ?? "no phone"}` : "—"}{against?.suspended && <span className="tag bad" style={{ marginLeft: 6 }}>suspended</span>}</dd>
            </dl>
            <div className="row">
              {against && <button className={against.suspended ? "" : "danger"} onClick={() => suspend(against, !against.suspended)}>{against.suspended ? "Reinstate" : "Suspend"} {against.full_name.split(" ")[0]}</button>}
              {reporter && <button onClick={() => suspend(reporter, !reporter.suspended)}>{reporter.suspended ? "Reinstate" : "Suspend"} reporter</button>}
            </div>
          </div>

          <div className="card stack">
            <h2 style={{ margin: 0 }}>Conversation with {reporter?.full_name.split(" ")[0] ?? "reporter"}</h2>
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
