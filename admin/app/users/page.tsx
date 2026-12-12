"use client";

import { useSearchParams } from "next/navigation";
import { Suspense, useEffect, useState } from "react";
import { supabase, when, LICENCES, type Profile, type Worker } from "@/lib/supabase";

export default function UsersPage() {
  return <Suspense fallback={<p className="muted">Loading…</p>}><Users /></Suspense>;
}

function Users() {
  const params = useSearchParams();
  const [role, setRole] = useState<"worker" | "customer" | "admin">("worker");
  const [q, setQ] = useState(params.get("q") ?? "");
  const [users, setUsers] = useState<Profile[] | null>(null);
  const [workers, setWorkers] = useState<Record<string, Worker>>({});
  const [editing, setEditing] = useState<string | null>(null);

  const load = async () => {
    const { data } = await supabase.from("profiles").select("*").eq("role", role).order("created_at", { ascending: false }).limit(500);
    setUsers((data ?? []) as Profile[]);
    if (role === "worker") {
      const { data: ws } = await supabase.from("workers").select("*");
      setWorkers(Object.fromEntries((ws ?? []).map((w) => [w.id, w as Worker])));
    }
  };
  useEffect(() => { load(); }, [role]); // eslint-disable-line react-hooks/exhaustive-deps

  async function suspend(u: Profile) {
    if (!confirm(`${u.suspended ? "Reinstate" : "Suspend"} ${u.full_name}?`)) return;
    const { error } = await supabase.rpc("admin_set_suspended", { p_user: u.id, p_suspended: !u.suspended });
    if (error) alert(error.message);
    load();
  }
  async function toggleLicence(w: Worker, code: string) {
    const next = w.licences.includes(code) ? w.licences.filter((l) => l !== code) : [...w.licences, code];
    const { error } = await supabase.rpc("admin_set_licences", { p_worker: w.id, p_licences: next });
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
          {(["worker", "customer", "admin"] as const).map((r) => <button key={r} aria-pressed={role === r} onClick={() => setRole(r)}>{r[0].toUpperCase() + r.slice(1)}s</button>)}
        </div>
        <input style={{ maxWidth: 280 }} placeholder="Search name or phone" value={q} onChange={(e) => setQ(e.target.value)} aria-label="Search users" />
      </div>
      <div className="card">
        {users === null ? <p className="muted">Loading…</p> : shown.length === 0 ? <p className="muted">No users.</p> : (
          <table>
            <thead><tr><th>Name</th><th>Phone</th>{role === "worker" && <><th>Services</th><th>Rating</th><th>Licences</th></>}<th>Joined</th><th></th></tr></thead>
            <tbody>
              {shown.map((u) => {
                const w = workers[u.id];
                return (
                  <tr key={u.id}>
                    <td>{u.full_name || "—"} {u.suspended && <span className="tag bad">suspended</span>} {w?.online && <span className="tag ok">online</span>}</td>
                    <td>{u.phone ?? "—"}</td>
                    {role === "worker" && (
                      <>
                        <td className="small">{w?.categories.join(", ") || "—"}</td>
                        <td>{w && w.rating_count ? `${Number(w.rating).toFixed(1)} (${w.rating_count})` : "New"}<div className="muted small">{w?.jobs_done ?? 0} jobs</div></td>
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
                              <button onClick={() => setEditing(u.id)} style={{ minHeight: 30, padding: "2px 10px" }}>Edit</button>
                            </div>
                          )}
                        </td>
                      </>
                    )}
                    <td className="muted">{when(u.created_at)}</td>
                    <td>{role !== "admin" && <button className={u.suspended ? "" : "danger"} onClick={() => suspend(u)}>{u.suspended ? "Reinstate" : "Suspend"}</button>}</td>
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
