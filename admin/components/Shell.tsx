"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { useEffect, useState } from "react";
import type { Session } from "@supabase/supabase-js";
import { checkWorkerAccess, configured, resetWorkerAccess, supabase, workerDb, type Profile } from "@/lib/supabase";

/** Sign-in gate + sidebar. Only customer-project profiles with role = 'admin' get in. */
export default function Shell({ children }: { children: React.ReactNode }) {
  const [session, setSession] = useState<Session | null | undefined>(undefined);
  const [me, setMe] = useState<Profile | null>(null);
  const [denied, setDenied] = useState<string | null>(null);
  const [openReports, setOpenReports] = useState(0);
  const [toast, setToast] = useState<string | null>(null);
  const path = usePathname();

  useEffect(() => {
    if (!configured) return;
    supabase.auth.getSession().then(({ data }) => setSession(data.session));
    const { data } = supabase.auth.onAuthStateChange((_e, s) => setSession(s));
    return () => data.subscription.unsubscribe();
  }, []);

  useEffect(() => {
    resetWorkerAccess();
    if (!session) { setMe(null); return; }
    supabase.from("profiles").select("*").eq("id", session.user.id).single().then(({ data }) => {
      if (!data || data.role !== "admin") {
        setDenied("This account is not an admin. Ask the owner to set your role to admin.");
        supabase.auth.signOut();
      } else {
        setDenied(null);
        setMe(data as Profile);
      }
    });
  }, [session]);

  // Live badge + alert for new reports, from both projects (customer reports and worker reports).
  useEffect(() => {
    if (!me) return;
    let live = true;
    let workerOk = false;
    const openCount = (db: typeof supabase) =>
      db.from("reports").select("id", { count: "exact", head: true }).in("status", ["open", "in_progress"])
        .then(({ count }) => count ?? 0);
    const load = async () => {
      const [c, w] = await Promise.all([openCount(supabase), workerOk ? openCount(workerDb) : Promise.resolve(0)]);
      if (live) setOpenReports(c + w);
    };
    const alertNew = (who: string) => (p: { new: Record<string, unknown> }) => {
      const r = p.new as { category: string; description: string };
      setToast(`New ${who} report: ${r.category}`);
      setTimeout(() => setToast(null), 6000);
      if (typeof Notification !== "undefined" && Notification.permission === "granted") {
        new Notification(`TukangGo ${who} report: ${r.category}`, { body: r.description.slice(0, 140) });
      }
      load();
    };
    load();
    if (typeof Notification !== "undefined" && Notification.permission === "default") Notification.requestPermission();
    const ch = supabase
      .channel("admin-reports")
      .on("postgres_changes", { event: "INSERT", schema: "public", table: "reports" }, alertNew("customer"))
      .on("postgres_changes", { event: "UPDATE", schema: "public", table: "reports" }, load)
      .subscribe();
    let wch: ReturnType<typeof workerDb.channel> | null = null;
    checkWorkerAccess().then((a) => {
      if (!live || !a.ok) return;
      workerOk = true;
      load();
      wch = workerDb
        .channel("admin-worker-reports")
        .on("postgres_changes", { event: "INSERT", schema: "public", table: "reports" }, alertNew("worker"))
        .on("postgres_changes", { event: "UPDATE", schema: "public", table: "reports" }, load)
        .subscribe();
    });
    return () => {
      live = false;
      supabase.removeChannel(ch);
      if (wch) workerDb.removeChannel(wch);
    };
  }, [me]);

  if (!configured) {
    return (
      <div className="login"><div className="card stack">
        <h1>Setup needed</h1>
        <p>Copy <code>admin/env.example</code> to <code>admin/.env.local</code>, fill in the customer and worker Supabase URLs and keys, then restart <code>npm run dev</code>.</p>
      </div></div>
    );
  }
  if (session === undefined) return <div className="login muted">Loading…</div>;
  if (!session || !me) return <Login denied={denied} />;

  const links: [string, string, number?][] = [["/", "Dashboard"], ["/reports", "Reports", openReports], ["/jobs", "Jobs"], ["/users", "Users"]];
  return (
    <div className="shell">
      <aside className="side">
        <div className="brand">TukangGo<small>Admin & customer service</small></div>
        <nav className="nav stack" style={{ gap: 2 }}>
          {links.map(([href, label, n]) => (
            <Link key={href} href={href} className={(href === "/" ? path === "/" : path.startsWith(href)) ? "on" : ""}>
              {label}{n ? <span className="count">{n}</span> : null}
            </Link>
          ))}
        </nav>
        <div style={{ marginTop: "auto" }} className="stack small">
          <span className="muted">Signed in as {me.full_name || session.user.email}</span>
          <button onClick={() => supabase.auth.signOut()}>Sign out</button>
        </div>
      </aside>
      <main className="main">{children}</main>
      {toast && <div className="toast" role="status">{toast}</div>}
    </div>
  );
}

function Login({ denied }: { denied: string | null }) {
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState<string | null>(denied);
  const [busy, setBusy] = useState(false);
  useEffect(() => setError(denied), [denied]);
  return (
    <div className="login">
      <form className="card stack" onSubmit={async (e) => {
        e.preventDefault(); setBusy(true); setError(null);
        const { error } = await supabase.auth.signInWithPassword({ email, password });
        if (error) setError(error.message);
        setBusy(false);
      }}>
        <div className="brand" style={{ padding: 0 }}>TukangGo<small>Admin & customer service</small></div>
        <label className="stack" style={{ gap: 4 }}>Email<input type="email" value={email} onChange={(e) => setEmail(e.target.value)} required /></label>
        <label className="stack" style={{ gap: 4 }}>Password<input type="password" value={password} onChange={(e) => setPassword(e.target.value)} required /></label>
        {error && <p className="err" style={{ margin: 0 }}>{error}</p>}
        <button className="primary" disabled={busy}>{busy ? "Signing in…" : "Sign in"}</button>
      </form>
    </div>
  );
}
