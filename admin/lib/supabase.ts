import { createClient, type SupabaseClient } from "@supabase/supabase-js";

const url = process.env.NEXT_PUBLIC_SUPABASE_URL ?? "";
const key = process.env.NEXT_PUBLIC_SUPABASE_ANON_KEY ?? "";
const workerUrl = process.env.NEXT_PUBLIC_WORKER_SUPABASE_URL ?? "";
const workerKey = process.env.NEXT_PUBLIC_WORKER_SUPABASE_ANON_KEY ?? "";

export const configured = url.startsWith("https://") && key.length > 0;
export const workerConfigured = workerUrl.startsWith("https://") && workerKey.length > 0;

/**
 * CUSTOMER project: the admin signs in here (profiles.role = 'admin').
 * Holds customers, admins and the marketplace (jobs, offers, chat, reviews, customer reports, proof photos).
 */
export const supabase = createClient(configured ? url : "https://example.supabase.co", configured ? key : "missing");

/**
 * WORKER project: worker accounts, skills/licences, online status, wallet, worker reports.
 * It trusts customer-project logins, so we send the admin's customer-project token.
 * Admin rights there come from the worker project's public.admins table. Never call workerDb.auth.*.
 */
export const workerDb = createClient(
  workerConfigured ? workerUrl : "https://example.supabase.co",
  workerConfigured ? workerKey : "missing",
  { accessToken: async () => (await supabase.auth.getSession()).data.session?.access_token ?? null },
);

/** Which project a report (or user) lives in. */
export type Source = "customer" | "worker";
export const dbFor = (src: Source): SupabaseClient => (src === "worker" ? workerDb : supabase);

/** Is the signed-in admin listed in the worker project's admins table? Cached per sign-in. */
export type WorkerAccess = { ok: boolean; reason: string | null };
let workerAccess: Promise<WorkerAccess> | null = null;
export function checkWorkerAccess(): Promise<WorkerAccess> {
  if (!workerConfigured) {
    return Promise.resolve({ ok: false, reason: "NEXT_PUBLIC_WORKER_SUPABASE_URL / NEXT_PUBLIC_WORKER_SUPABASE_ANON_KEY are not set in admin/.env.local." });
  }
  workerAccess ??= (async (): Promise<WorkerAccess> => {
    const { data: s } = await supabase.auth.getSession();
    const uid = s.session?.user.id;
    if (!uid) return { ok: false, reason: "Not signed in." };
    // admins is readable only by admins, so an empty result means "not an admin there".
    const { data, error } = await workerDb.from("admins").select("id").eq("id", uid).maybeSingle();
    if (error) return { ok: false, reason: error.message };
    return data ? { ok: true, reason: null } : { ok: false, reason: null };
  })();
  const p = workerAccess;
  // Don't cache transient failures forever.
  p.then((a) => { if (!a.ok && a.reason && workerAccess === p) workerAccess = null; });
  return p;
}
export const resetWorkerAccess = () => { workerAccess = null; };

/** Customer-project profile (customers and admins). */
export type Profile = { id: string; role: "customer" | "admin"; full_name: string; phone: string | null; phone_verified: boolean; suspended: boolean; created_at: string };
/** Worker-project profile. */
export type WorkerProfile = { id: string; role: "worker"; full_name: string; phone: string | null; phone_verified: boolean; suspended: boolean; created_at: string };
/** Someone shown on a report / job, with the project they live in. */
export type Person = { id: string; kind: Source; full_name: string; phone: string | null; suspended: boolean | null };

export type Job = {
  id: string; customer_id: string; customer_name: string; customer_phone: string | null;
  worker_id: string | null; worker_name: string | null; worker_phone: string | null;
  job_type_id: number; job_name: string; category_id: string; requires_licence: string | null;
  offer_price: number; min_price: number; max_price: number; note: string | null; address_full: string; area_label: string;
  lat: number; lng: number; status: string; proof_path: string | null; payout_held: boolean;
  created_at: string; accepted_at: string | null; en_route_at: string | null; arrived_at: string | null;
  started_at: string | null; completed_at: string | null; cancelled_at: string | null;
};
/** Report row from either project; `source` is added client-side. Worker reports have no against_user_id. */
export type Report = {
  id: string; source: Source; reporter_id: string; reporter_role: string; job_id: string | null; against_user_id: string | null;
  category: string; description: string; photo_paths: string[]; status: string; admin_notes: string | null;
  created_at: string; updated_at: string; resolved_at: string | null;
};
export const tagReports = (rows: unknown[] | null, source: Source): Report[] =>
  (rows ?? []).map((r) => {
    const row = r as Omit<Report, "source" | "against_user_id"> & { against_user_id?: string | null };
    return { ...row, against_user_id: row.against_user_id ?? null, source };
  });
export const reportHref = (r: Pick<Report, "id" | "source">) => `/reports/${r.id}${r.source === "worker" ? "?src=worker" : ""}`;

export type ReportMessage = { id: number; report_id: string; sender_id: string; from_admin: boolean; body: string; created_at: string };
export type Message = { id: number; job_id: string; sender_id: string; sender_role: "customer" | "worker"; body: string; created_at: string };
export type WalletEntry = { id: number; worker_id: string; job_id: string | null; kind: string; amount: number; status: string; available_at: string; note: string | null; created_at: string };
/** Worker project `workers` row. */
export type Worker = { id: string; categories: string[]; licences: string[]; online: boolean };
/** Customer project `worker_stats` row. */
export type WorkerStats = { worker_id: string; rating: number; rating_count: number; jobs_done: number };

export const rm = (v: number) => (Number.isInteger(Number(v)) ? `RM ${Number(v)}` : `RM ${Number(v).toFixed(2)}`);
export const when = (iso: string | null | undefined) =>
  iso ? new Date(iso).toLocaleString("en-MY", { day: "numeric", month: "short", hour: "numeric", minute: "2-digit" }) : "—";
export const ago = (iso: string) => {
  const s = (Date.now() - new Date(iso).getTime()) / 1000;
  if (s < 60) return "just now";
  if (s < 3600) return `${Math.floor(s / 60)} min ago`;
  if (s < 86400) return `${Math.floor(s / 3600)} h ago`;
  return `${Math.floor(s / 86400)} d ago`;
};
export const ref = (id: string) => id.slice(0, 8).toUpperCase();
export const STATUS_LABEL: Record<string, string> = {
  searching: "Searching", no_match: "No match", accepted: "Accepted", en_route: "On the way", arrived: "Arrived",
  working: "Working", completed: "Completed", cancelled: "Cancelled",
};
export const LICENCES: [string, string][] = [
  ["plumb", "Certified plumber card"], ["st", "Energy Commission wireman cert"], ["ac", "Aircon technician cert"],
  ["cidb", "CIDB Green Card"], ["gdl", "Lorry driving licence (GDL)"],
];
