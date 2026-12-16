"use client";

import { useEffect, useState } from "react";
import { checkWorkerAccess, type WorkerAccess } from "@/lib/supabase";

/** null while checking, then whether worker-project data is readable by this admin. */
export function useWorkerAccess(): WorkerAccess | null {
  const [access, setAccess] = useState<WorkerAccess | null>(null);
  useEffect(() => {
    let live = true;
    checkWorkerAccess().then((a) => { if (live) setAccess(a); });
    return () => { live = false; };
  }, []);
  return access;
}

/** Shown on pages that need worker-project data when the admin can't read it. */
export function WorkerBanner({ access }: { access: WorkerAccess | null }) {
  if (!access || access.ok) return null;
  return (
    <div className="card small" role="alert" style={{ background: "var(--goldbg)", borderColor: "var(--gold)", marginBottom: 12 }}>
      <b>Worker data hidden:</b> add your admin user id to the worker project&apos;s <code>admins</code> table (see README).
      {access.reason && <div className="muted">Worker project said: {access.reason}</div>}
    </div>
  );
}
