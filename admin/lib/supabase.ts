import { createClient } from "@supabase/supabase-js";

const url = process.env.NEXT_PUBLIC_SUPABASE_URL ?? "";
const key = process.env.NEXT_PUBLIC_SUPABASE_ANON_KEY ?? "";

export const configured = url.startsWith("https://") && key.length > 0;

// Same database as the apps. Admin rights come from profiles.role = 'admin' (checked by RLS on the server).
export const supabase = createClient(configured ? url : "https://example.supabase.co", configured ? key : "missing");

export type Profile = { id: string; role: "customer" | "worker" | "admin"; full_name: string; phone: string | null; suspended: boolean; created_at: string };
export type Job = {
  id: string; customer_id: string; worker_id: string | null; job_name: string; category_id: string;
  offer_price: number; min_price: number; max_price: number; note: string | null; address_full: string; area_label: string;
  lat: number; lng: number; status: string; proof_path: string | null; payout_held: boolean;
  created_at: string; accepted_at: string | null; en_route_at: string | null; arrived_at: string | null;
  started_at: string | null; completed_at: string | null; cancelled_at: string | null;
};
export type Report = {
  id: string; reporter_id: string; reporter_role: string; job_id: string | null; against_user_id: string | null;
  category: string; description: string; photo_paths: string[]; status: string; admin_notes: string | null;
  created_at: string; updated_at: string; resolved_at: string | null;
};
export type ReportMessage = { id: number; report_id: string; sender_id: string; from_admin: boolean; body: string; created_at: string };
export type Message = { id: number; job_id: string; sender_id: string; body: string; created_at: string };
export type WalletEntry = { id: number; worker_id: string; job_id: string | null; kind: string; amount: number; status: string; available_at: string; note: string | null; created_at: string };
export type Worker = { id: string; categories: string[]; licences: string[]; online: boolean; rating: number; rating_count: number; jobs_done: number };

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
