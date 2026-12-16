"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { supabase, rm, when, type Job } from "@/lib/supabase";
import { JobStatusTag } from "@/components/Tags";

const FILTERS: [string, string[] | null][] = [
  ["In progress", ["accepted", "en_route", "arrived", "working"]], ["Searching", ["searching", "no_match"]],
  ["Completed", ["completed"]], ["Cancelled", ["cancelled"]], ["All", null],
];

export default function JobsPage() {
  const [filter, setFilter] = useState(0);
  const [jobs, setJobs] = useState<Job[] | null>(null);
  useEffect(() => {
    const load = async () => {
      let q = supabase.from("jobs").select("*").order("created_at", { ascending: false }).limit(200);
      const st = FILTERS[filter][1];
      if (st) q = q.in("status", st);
      const { data } = await q;
      setJobs((data ?? []) as Job[]);
    };
    load();
    const t = setInterval(load, 10000);
    return () => clearInterval(t);
  }, [filter]);

  return (
    <>
      <h1>Jobs</h1>
      <p className="sub">Every job across both apps. Open one to see the timeline, chat, photo proof and payout.</p>
      <div className="tabs">
        {FILTERS.map(([label], i) => <button key={label} aria-pressed={filter === i} onClick={() => setFilter(i)}>{label}</button>)}
      </div>
      <div className="card">
        {jobs === null ? <p className="muted">Loading…</p> : jobs.length === 0 ? <p className="muted">No jobs.</p> : (
          <table>
            <thead><tr><th>Job</th><th>Customer → worker</th><th>Area</th><th>Price</th><th>Status</th><th>Created</th></tr></thead>
            <tbody>
              {jobs.map((j) => (
                <tr key={j.id} className="click" onClick={() => (location.href = `/jobs/${j.id}`)}>
                  <td><Link href={`/jobs/${j.id}`}>{j.job_name}</Link>{j.payout_held && <span className="tag gold" style={{ marginLeft: 6 }}>payout held</span>}</td>
                  <td>{j.customer_name || "—"} <span className="muted">→</span> {j.worker_name ?? <span className="muted">—</span>}</td>
                  <td>{j.area_label}</td><td>{rm(j.offer_price)}</td><td><JobStatusTag status={j.status} /></td><td className="muted">{when(j.created_at)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </>
  );
}
