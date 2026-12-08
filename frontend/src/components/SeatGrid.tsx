import type { Seat } from "../api/types";
import { formatPrice } from "../lib/format";

type Look = "available" | "mine" | "held" | "booked";

const STYLES: Record<Look, string> = {
  available: "bg-slate-700 hover:bg-slate-600 cursor-pointer",
  mine: "bg-emerald-500 text-slate-950 hover:bg-emerald-400 cursor-pointer",
  held: "bg-amber-600/60 cursor-not-allowed",
  booked: "bg-slate-900 text-slate-600 cursor-not-allowed",
};

const LABELS: Record<Look, string> = {
  available: "Available",
  mine: "Your seat",
  held: "Held by someone else",
  booked: "Sold",
};

function lookOf(seat: Seat, mine: Set<number>): Look {
  if (seat.status === "BOOKED") return "booked";
  if (mine.has(seat.id)) return "mine";
  return seat.status === "HELD" ? "held" : "available";
}

interface Props {
  seats: Seat[];
  mine: Set<number>;
  onToggle(seat: Seat): void;
}

export function SeatGrid({ seats, mine, onToggle }: Props) {
  const rows = [...new Set(seats.map((s) => s.row))];
  return (
    <div>
      <div className="overflow-x-auto">
        <div className="inline-block min-w-full space-y-2">
          <div className="mb-4 rounded bg-slate-800 py-1 text-center text-xs tracking-widest text-slate-400">STAGE</div>
          {rows.map((row) => (
            <div key={row} className="flex items-center justify-center gap-1">
              <span className="w-6 text-sm text-slate-400">{row}</span>
              {seats
                .filter((s) => s.row === row)
                .map((seat) => {
                  const look = lookOf(seat, mine);
                  const label = `Row ${seat.row} seat ${seat.number}, ${LABELS[look]}, ${formatPrice(seat.priceCents)}`;
                  return (
                    <button
                      key={seat.id}
                      type="button"
                      title={label}
                      aria-label={label}
                      aria-pressed={look === "mine"}
                      disabled={look === "held" || look === "booked"}
                      onClick={() => onToggle(seat)}
                      className={`h-8 w-8 shrink-0 rounded text-xs ${STYLES[look]}`}
                    >
                      {seat.number}
                    </button>
                  );
                })}
            </div>
          ))}
        </div>
      </div>
      <ul className="mt-4 flex flex-wrap justify-center gap-4 text-xs text-slate-400">
        {(Object.keys(LABELS) as Look[]).map((look) => (
          <li key={look} className="flex items-center gap-1">
            <span className={`inline-block h-3 w-3 rounded ${STYLES[look]}`} />
            {LABELS[look]}
          </li>
        ))}
      </ul>
    </div>
  );
}
