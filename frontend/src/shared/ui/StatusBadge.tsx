import { CheckCircle2, CircleDot, Clock, PauseCircle } from "lucide-react";
import { STATUS_CONFIG } from "../lib/constants";
import { cn } from "../lib/utils";
import type { Status } from "../types";

const STATUS_ICON = {
  new: CircleDot,
  in_progress: Clock,
  paused: PauseCircle,
  done: CheckCircle2,
} as const;

export function StatusBadge({ status, size = "sm" }: { status: Status; size?: "sm" | "md" }) {
  const config = STATUS_CONFIG[status];
  const Icon = STATUS_ICON[status];

  return (
    <span
      className={cn(
        "inline-flex items-center gap-1.5 font-medium rounded-full",
        size === "sm" && "text-xs px-2.5 py-0.5",
        size === "md" && "text-sm px-3 py-1"
      )}
      style={{ color: config.color, backgroundColor: config.bg }}
      aria-label={`Статус: ${config.label}`}
    >
      <Icon
        className={size === "sm" ? "h-3 w-3 shrink-0" : "h-3.5 w-3.5 shrink-0"}
        aria-hidden="true"
      />
      {config.label}
    </span>
  );
}
