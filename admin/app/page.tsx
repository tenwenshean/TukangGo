"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { supabase, workerDb, ago, ref, reportHref, tagReports, type Report } from "@/lib/supabase";
import { useWorkerAccess, WorkerBanner } from "@/components/WorkerAccess";
import { ReportStatusTag } from "@/components/Tags";

export default function Dashboard() {
  const [stats, setStats] = useState<Record<string, number>>({});
  const [reports, setReports] = useState<Report[]>([]);

  const access = useWorkerAccess();

  useEffect(() => {
    if (!access) return;
    const today = new Date(); today.setHours(0, 0, 0, 0);
    const workerOk = access.ok;
    const count = async (key: string, qs: PromiseLike<{ count: number | null }>[]) => {
      const res = await Promise.all(qs);
      setStats((s) => ({ ...s, [key]: res.reduce((n, r) => n + (r.count ?? 0), 0) }));
    };
    // Reports live in both projects; jobs in the customer project; online status in the worker project.
    const reportCount = (status: string) => [
      supabase.from("reports").select("id", { count: "exact", head: true }).eq("status", status),
      ...(workerOk ? [workerDb.from("reports").select("id", { count: "exact", head: true }).eq("status", status)] : []),
    ];
    const load = () => {
      count("open", reportCount("open"));
      count("progress", reportCount("in_progress"));
      count("searching", [supabase.from("jobs").select("id", { count: "exact", head: true }).eq("status", "searching")]);
      count("active", [supabase.from("jobs").select("id", { count: "exact", head: true }).in("status", ["accepted", "en_route", "arrived", "working"])]);
      count("done", [supabase.from("jobs").select("id", { count: "exact", head: true }).eq("status", "completed").gte("completed_at", today.toISOString())]);
      if (workerOk) count("online", [workerDb.from("workers").select("id", { count: "exact", head: true }).eq("online", true)]);
      count("nomatch", [supabase.from("jobs").select("id", { count: "exact", head: true }).eq("status", "no_match").gte("created_at", today.toISOString())]);
      const recent = (db: typeof supabase) =>
        db.from("reports").select("*").in("status", ["open", "in_progress"]).order("created_at", { ascending: false }).limit(8);
      Promise.all([recent(supabase), workerOk ? recent(workerDb) : Promise.resolve({ data: [] })]).then(([c, w]) => {
        const all = [...tagReports(c.data, "customer"), ...tagReports(w.data, "worker")]
          .sort((a, b) => b.created_at.localeCompare(a.created_at)).slice(0, 8);
        setReports(all);
      });
    };
    load();
    const t = setInterval(load, 15000);
    return () => clearInterval(t);
  }, [access]);

  const tiles: [string, string][] = [
    ["open", "Open reports"], ["progress", "Reports in progress"], ["active", "Jobs in progress"], ["searching", "Jobs searching now"],
    ["done", "Completed today"], ["nomatch", "No match today"], ["online", "Workers online"],
  ];
  return (
    <>
      <h1>Today</h1>
      <p className="sub">Live numbers refresh every 15 seconds. New reports also pop up as a notification.</p>
      <WorkerBanner access={access} />
      <div className="grid stats">
        {tiles.map(([k, label]) => (
          <div key={k} className="card stat"><b>{stats[k] ?? "–"}</b><span>{label}</span></div>
        ))}
      </div>
      <div className="card" style={{ marginTop: 16 }}>
        <div className="row between"><h2>Needs attention</h2><Link href="/reports" className="small">All reports →</Link></div>
        {reports.length === 0 ? <p className="muted">No open reports. 🎉</p> : (
          <table>
            <thead><tr><th>Ref</th><th>From</th><th>Category</th><th>Status</th><th>When</th></tr></thead>
            <tbody>
              {reports.map((r) => (
                <tr key={`${r.source}-${r.id}`} className="click" onClick={() => (location.href = reportHref(r))}>
                  <td><Link href={reportHref(r)}>{ref(r.id)}</Link></td>
                  <td>{r.reporter_role}</td><td>{r.category}</td><td><ReportStatusTag status={r.status} /></td><td className="muted">{ago(r.created_at)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </>
  );
}
