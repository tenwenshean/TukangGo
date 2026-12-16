"use client";

import { useSearchParams } from "next/navigation";
import { Suspense, useCallback, useEffect, useState } from "react";
import { supabase, workerDb, when, LICENCES, type Profile, type Worker, type WorkerProfile, type WorkerStats } from "@/lib/supabase";
import { useWorkerAccess, WorkerBanner } from "@/components/WorkerAccess";

export default function UsersPage() {
  return <Suspense fallback={<p className="muted">Loading…</p>}><Users /></Suspense>;
}

type Tab = "worker" | "customer" | "admin";
const TABS: [Tab, string][] = [["worker", "Workers"], ["customer", "Customers"], ["admin", "Admins"]];
type Row = (Profile | WorkerProfile);

function Users() {
  const params = useSearchParams();
  const access = useWorkerAccess();
  const initial = params.get("tab");
  const [tab, setTab] = useState<Tab>(initial === "customer" || initial === "admin" ? initial : "worker");
  const [q, setQ] = useState(params.get("q") ?? "");
  const [users, setUsers] = useState<Row[] | null>(null);
  const [workers, setWorkers] = useState<Record<string, Worker>>({});
  const [stats, setStats] = useState<Record<string, WorkerStats>>({});
  const [editing, setEditing] = useState<string | null>(null);

  const load = useCallback(async () => {
    if (tab === "worker") {
      // Worker accounts live in the worker project; rating / jobs done in the customer project's worker_stats.
      if (!access?.ok) { setUsers([]); return; }
      const [{ data: ps }, { data: ws }, { data: ss }] = await Promise.all([
        workerDb.from("profiles").select("*").order("created_at", { ascending: false }).limit(500),
        workerDb.from("workers").select("*"),
        supabase.from("worker_stats").select("*"),
      ]);
      setUsers((ps ?? []) as WorkerProfile[]);
      setWorkers(Object.fromEntries(((ws ?? []) as Worker[]).map((w) => [w.id, w])));
      setStats(Object.fromEntries(((ss ?? []) as WorkerStats[]).map((s) => [s.worker_id, s])));
    } else {
      const { data } = await supabase.from("profiles").select("*").eq("role", tab).order("created_at", { ascending: false }).limit(500);
      setUsers((data ?? []) as Profile[]);
    }
  }, [tab, access]);
  useEffect(() => { if (access) { setUsers(null); load(); } }, [load, access]);

  async function suspend(u: Row) {
    if (!confirm(`${u.suspended ? "Reinstate" : "Suspend"} ${u.full_name}?`)) return;
    // Each project suspends its own users.
    const db = tab === "worker" ? workerDb : supabase;
    const { error } = await db.rpc("admin_set_suspended", { p_user: u.id, p_suspended: !u.suspended });
    if (error) alert(error.message);
    load();
  }
  async function toggleLicence(w: Worker, code: string) {
    const next = w.licences.includes(code) ? w.licences.filter((l) => l !== code) : [...w.licences, code];
    const { error } = await workerDb.rpc("admin_set_licences", { p_worker: w.id, p_licences: next });
    if (error) alert(error.message);
    load();
  }

  const shown = (users ?? []).filter((u) => !q.trim() || `${u.full_name} ${u.phone ?? ""}`.toLowerCase().includes(q.trim().toLowerCase()));
  return (
    <>
      <h1>Users</h1>
      <p className="sub">Suspend accounts and approve worker licences. Approved licences unlock licensed jobs straight away.</p>
      <div className="row between" style={{ marginBottom: 12 }}>
        <div className="tabs" style={{ margin: 0 }}>
          {TABS.map(([t, label]) => <button key={t} aria-pressed={tab === t} onClick={() => setTab(t)}>{label}</button>)}
        </div>
        <input style={{ maxWidth: 280 }} placeholder="Search name or phone" value={q} onChange={(e) => setQ(e.target.value)} aria-label="Search users" />
      </div>
      {tab === "worker" && <WorkerBanner access={access} />}
      <div className="card">
        {users === null ? <p className="muted">Loading…</p> : shown.length === 0 ? <p className="muted">No users.</p> : (
          <table>
            <thead><tr><th>Name</th><th>Phone</th>{tab === "worker" && <><th>Services</th><th>Rating</th><th>Licences</th></>}<th>Joined</th><th></th></tr></thead>
            <tbody>
              {shown.map((u) => {
                const w = tab === "worker" ? workers[u.id] : undefined;
                const st = tab === "worker" ? stats[u.id] : undefined;
                return (
                  <tr key={u.id}>
                    <td>{u.full_name || "—"} {u.suspended && <span className="tag bad">suspended</span>} {w?.online && <span className="tag ok">online</span>}</td>
                    <td>{u.phone ?? "—"} {u.phone && (u.phone_verified ? <span className="tag ok">verified</span> : <span className="tag mute">unverified</span>)}</td>
                    {tab === "worker" && (
                      <>
                        <td className="small">{w?.categories.join(", ") || "—"}</td>
                        <td>{st && st.rating_count ? `${Number(st.rating).toFixed(1)} (${st.rating_count})` : "New"}<div className="muted small">{st?.jobs_done ?? 0} jobs</div></td>
                        <td>
                          {editing === u.id && w ? (
                            <div className="stack" style={{ gap: 4 }}>
                              {LICENCES.map(([code, label]) => (
                                <label key={code} className="row small" style={{ gap: 6 }}>
                                  <input type="checkbox" style={{ width: "auto" }} checked={w.licences.includes(code)} onChange={() => toggleLicence(w, code)} />{label}
                                </label>
                              ))}
                              <button onClick={() => setEditing(null)}>Done</button>
                            </div>
                          ) : (
                            <div className="row" style={{ gap: 4 }}>
                              {w?.licences.map((l) => <span key={l} className="tag ok">{l.toUpperCase()}</span>)}
                              {w && <button onClick={() => setEditing(u.id)} style={{ minHeight: 30, padding: "2px 10px" }}>Edit</button>}
                            </div>
                          )}
                        </td>
                      </>
                    )}
                    <td className="muted">{when(u.created_at)}</td>
                    <td>{tab !== "admin" && <button className={u.suspended ? "" : "danger"} onClick={() => suspend(u)}>{u.suspended ? "Reinstate" : "Suspend"}</button>}</td>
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
