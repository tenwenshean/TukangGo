"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { supabase, ago, ref, type Report } from "@/lib/supabase";
import { ReportStatusTag } from "@/components/Tags";

export default function Dashboard() {
  const [stats, setStats] = useState<Record<string, number>>({});
  const [reports, setReports] = useState<Report[]>([]);

  useEffect(() => {
    const today = new Date(); today.setHours(0, 0, 0, 0);
    const count = async (key: string, q: PromiseLike<{ count: number | null }>) => {
      const { count } = await q;
      setStats((s) => ({ ...s, [key]: count ?? 0 }));
    };
    const load = () => {
      count("open", supabase.from("reports").select("id", { count: "exact", head: true }).eq("status", "open"));
      count("progress", supabase.from("reports").select("id", { count: "exact", head: true }).eq("status", "in_progress"));
      count("searching", supabase.from("jobs").select("id", { count: "exact", head: true }).eq("status", "searching"));
      count("active", supabase.from("jobs").select("id", { count: "exact", head: true }).in("status", ["accepted", "en_route", "arrived", "working"]));
      count("done", supabase.from("jobs").select("id", { count: "exact", head: true }).eq("status", "completed").gte("completed_at", today.toISOString()));
      count("online", supabase.from("workers").select("id", { count: "exact", head: true }).eq("online", true));
      count("nomatch", supabase.from("jobs").select("id", { count: "exact", head: true }).eq("status", "no_match").gte("created_at", today.toISOString()));
      supabase.from("reports").select("*").in("status", ["open", "in_progress"]).order("created_at", { ascending: false }).limit(8)
        .then(({ data }) => setReports((data ?? []) as Report[]));
    };
    load();
    const t = setInterval(load, 15000);
    return () => clearInterval(t);
  }, []);

  const tiles: [string, string][] = [
    ["open", "Open reports"], ["progress", "Reports in progress"], ["active", "Jobs in progress"], ["searching", "Jobs searching now"],
    ["done", "Completed today"], ["nomatch", "No match today"], ["online", "Workers online"],
  ];
  return (
    <>
      <h1>Today</h1>
      <p className="sub">Live numbers refresh every 15 seconds. New reports also pop up as a notification.</p>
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
                <tr key={r.id} className="click" onClick={() => (location.href = `/reports/${r.id}`)}>
                  <td><Link href={`/reports/${r.id}`}>{ref(r.id)}</Link></td>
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
