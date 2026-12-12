"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { supabase, ago, ref, type Profile, type Report } from "@/lib/supabase";
import { ReportStatusTag } from "@/components/Tags";

const FILTERS: [string, string[]][] = [
  ["Open", ["open"]], ["In progress", ["in_progress"]], ["Resolved", ["resolved"]], ["Dismissed", ["dismissed"]],
  ["All", ["open", "in_progress", "resolved", "dismissed"]],
];

export default function ReportsPage() {
  const [filter, setFilter] = useState(0);
  const [reports, setReports] = useState<Report[] | null>(null);
  const [names, setNames] = useState<Record<string, string>>({});
  const [q, setQ] = useState("");

  useEffect(() => {
    const load = async () => {
      const { data } = await supabase.from("reports").select("*").in("status", FILTERS[filter][1])
        .order("created_at", { ascending: false }).limit(200);
      const list = (data ?? []) as Report[];
      setReports(list);
      const ids = [...new Set(list.flatMap((r) => [r.reporter_id, r.against_user_id]).filter(Boolean))] as string[];
      if (ids.length) {
        const { data: ps } = await supabase.from("profiles").select("id, full_name").in("id", ids);
        setNames(Object.fromEntries((ps ?? []).map((p: Pick<Profile, "id" | "full_name">) => [p.id, p.full_name])));
      }
    };
    load();
    const ch = supabase.channel("reports-list")
      .on("postgres_changes", { event: "*", schema: "public", table: "reports" }, load)
      .subscribe();
    return () => { supabase.removeChannel(ch); };
  }, [filter]);

  const shown = (reports ?? []).filter((r) => {
    const s = q.trim().toLowerCase();
    if (!s) return true;
    return [ref(r.id), r.category, r.description, names[r.reporter_id] ?? "", names[r.against_user_id ?? ""] ?? ""]
      .some((x) => x.toLowerCase().includes(s));
  });

  return (
    <>
      <h1>Reports</h1>
      <p className="sub">Problems sent from the customer and worker apps. Replies you write show up in their app.</p>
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
              {shown.map((r) => (
                <tr key={r.id} className="click" onClick={() => (location.href = `/reports/${r.id}`)}>
                  <td><Link href={`/reports/${r.id}`}>{ref(r.id)}</Link></td>
                  <td>{names[r.reporter_id] ?? "?"} <span className="muted small">({r.reporter_role})</span></td>
                  <td>{r.against_user_id ? names[r.against_user_id] ?? "?" : <span className="muted">—</span>}</td>
                  <td>{r.category}<div className="muted small">{r.description.slice(0, 80)}{r.description.length > 80 ? "…" : ""}</div></td>
                  <td><ReportStatusTag status={r.status} /></td>
                  <td className="muted">{ago(r.updated_at)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </>
  );
}
