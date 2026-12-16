"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { supabase, workerDb, ago, ref, reportHref, tagReports, type Report } from "@/lib/supabase";
import { ReportStatusTag } from "@/components/Tags";
import { useWorkerAccess, WorkerBanner } from "@/components/WorkerAccess";

const FILTERS: [string, string[]][] = [
  ["Open", ["open"]], ["In progress", ["in_progress"]], ["Resolved", ["resolved"]], ["Dismissed", ["dismissed"]],
  ["All", ["open", "in_progress", "resolved", "dismissed"]],
];

type NameRow = { id: string; full_name: string };
type JobNames = { id: string; customer_name: string; worker_name: string | null };

export default function ReportsPage() {
  const access = useWorkerAccess();
  const [filter, setFilter] = useState(0);
  const [reports, setReports] = useState<Report[] | null>(null);
  // Names keyed by `${project}:${user id}`; ids from the two projects are separate.
  const [names, setNames] = useState<Record<string, string>>({});
  const [jobs, setJobs] = useState<Record<string, JobNames>>({});
  const [q, setQ] = useState("");

  useEffect(() => {
    if (!access) return;
    const workerOk = access.ok;
    let live = true;
    const load = async () => {
      const list = (db: typeof supabase) => db.from("reports").select("*").in("status", FILTERS[filter][1])
        .order("created_at", { ascending: false }).limit(200);
      const [c, w] = await Promise.all([list(supabase), workerOk ? list(workerDb) : Promise.resolve({ data: [] })]);
      const all = [...tagReports(c.data, "customer"), ...tagReports(w.data, "worker")]
        .sort((a, b) => b.created_at.localeCompare(a.created_at));
      if (!live) return;
      setReports(all);

      // Customer reporters -> customer project; worker reporters and customer reports' "against" (a worker) -> worker project.
      const custIds = [...new Set(all.filter((r) => r.source === "customer").map((r) => r.reporter_id))];
      const workerIds = [...new Set(all.flatMap((r) => (r.source === "worker" ? [r.reporter_id] : r.against_user_id ? [r.against_user_id] : [])))];
      const jobIds = [...new Set(all.map((r) => r.job_id).filter(Boolean))] as string[];
      const [cp, wp, js] = await Promise.all([
        custIds.length ? supabase.from("profiles").select("id, full_name").in("id", custIds) : Promise.resolve({ data: [] }),
        workerOk && workerIds.length ? workerDb.from("profiles").select("id, full_name").in("id", workerIds) : Promise.resolve({ data: [] }),
        jobIds.length ? supabase.from("jobs").select("id, customer_name, worker_name").in("id", jobIds) : Promise.resolve({ data: [] }),
      ]);
      if (!live) return;
      setNames({
        ...Object.fromEntries(((cp.data ?? []) as NameRow[]).map((p) => [`customer:${p.id}`, p.full_name])),
        ...Object.fromEntries(((wp.data ?? []) as NameRow[]).map((p) => [`worker:${p.id}`, p.full_name])),
      });
      setJobs(Object.fromEntries(((js.data ?? []) as JobNames[]).map((j) => [j.id, j])));
    };
    load();
    const ch = supabase.channel("reports-list")
      .on("postgres_changes", { event: "*", schema: "public", table: "reports" }, load)
      .subscribe();
    const wch = workerOk
      ? workerDb.channel("worker-reports-list").on("postgres_changes", { event: "*", schema: "public", table: "reports" }, load).subscribe()
      : null;
    return () => {
      live = false;
      supabase.removeChannel(ch);
      if (wch) workerDb.removeChannel(wch);
    };
  }, [filter, access]);

  const reporterName = (r: Report) => names[`${r.source}:${r.reporter_id}`] ?? "?";
  /** Customer report: the worker on the job. Worker report: the customer on the job. */
  const aboutName = (r: Report): string | null => {
    const j = r.job_id ? jobs[r.job_id] : undefined;
    if (r.source === "customer") {
      if (!r.against_user_id) return null;
      return names[`worker:${r.against_user_id}`] ?? j?.worker_name ?? "?";
    }
    return j ? j.customer_name || "?" : null;
  };

  const shown = (reports ?? []).filter((r) => {
    const s = q.trim().toLowerCase();
    if (!s) return true;
    return [ref(r.id), r.category, r.description, r.source, reporterName(r), aboutName(r) ?? ""]
      .some((x) => x.toLowerCase().includes(s));
  });

  return (
    <>
      <h1>Reports</h1>
      <p className="sub">Problems sent from the customer and worker apps. Replies you write show up in their app.</p>
      <WorkerBanner access={access} />
      <div className="row between" style={{ marginBottom: 12 }}>
        <div className="tabs" style={{ margin: 0 }}>
          {FILTERS.map(([label], i) => (
            <button key={label} aria-pressed={filter === i} onClick={() => setFilter(i)}>{label}</button>
          ))}
        </div>
        <input style={{ maxWidth: 280 }} placeholder="Search ref, name, text" value={q} onChange={(e) => setQ(e.target.value)} aria-label="Search reports" />
      </div>
      <div className="card">
        {reports === null ? <p className="muted">Loading…</p> : shown.length === 0 ? <p className="muted">Nothing here.</p> : (
          <table>
            <thead><tr><th>Ref</th><th>From</th><th>About</th><th>Category</th><th>Status</th><th>Updated</th></tr></thead>
            <tbody>
              {shown.map((r) => {
                const about = aboutName(r);
                return (
                  <tr key={`${r.source}-${r.id}`} className="click" onClick={() => (location.href = reportHref(r))}>
                    <td><Link href={reportHref(r)}>{ref(r.id)}</Link></td>
                    <td>{reporterName(r)} <span className={`tag ${r.source === "worker" ? "gold" : ""}`}>{r.source}</span></td>
                    <td>{about ?? <span className="muted">—</span>}</td>
                    <td>{r.category}<div className="muted small">{r.description.slice(0, 80)}{r.description.length > 80 ? "…" : ""}</div></td>
                    <td><ReportStatusTag status={r.status} /></td>
                    <td className="muted">{ago(r.updated_at)}</td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        )}
      </div>
    </>
  );
}
