"use client";

import Link from "next/link";
import { useParams } from "next/navigation";
import JobPanel from "@/components/JobPanel";

export default function JobDetail() {
  const { id } = useParams<{ id: string }>();
  return (
    <div className="stack">
      <Link href="/jobs" className="small">← All jobs</Link>
      <JobPanel jobId={id} />
    </div>
  );
}
