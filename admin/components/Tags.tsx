import { STATUS_LABEL } from "@/lib/supabase";

export function JobStatusTag({ status }: { status: string }) {
  const cls = status === "completed" ? "ok" : status === "cancelled" ? "mute" : status === "no_match" ? "gold" : "";
  return <span className={`tag ${cls}`}>{STATUS_LABEL[status] ?? status}</span>;
}

export function ReportStatusTag({ status }: { status: string }) {
  const map: Record<string, [string, string]> = {
    open: ["Open", "bad"], in_progress: ["In progress", "gold"], resolved: ["Resolved", "ok"], dismissed: ["Dismissed", "mute"],
  };
  const [label, cls] = map[status] ?? [status, ""];
  return <span className={`tag ${cls}`}>{label}</span>;
}
