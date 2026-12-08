import { useEffect, useState } from "react";
import { Link } from "react-router";
import { toApiError } from "../api/client";
import { listEvents } from "../api/endpoints";
import type { TicketEvent } from "../api/types";
import { formatDate } from "../lib/format";

export function EventsPage() {
  const [events, setEvents] = useState<TicketEvent[] | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    listEvents()
      .then(setEvents)
      .catch((e) => setError(toApiError(e).message));
  }, []);

  if (error) return <p role="alert">{error}</p>;
  if (!events) return <p className="text-slate-400">Loading events...</p>;
  if (events.length === 0) return <p>No events yet. Start the backend with SEED_ENABLED=true to add demo events.</p>;

  return (
    <ul className="grid gap-4 sm:grid-cols-2">
      {events.map((event) => (
        <li key={event.id}>
          <Link
            to={`/events/${event.id}`}
            className="block h-full rounded-lg border border-slate-800 bg-slate-900 p-4 hover:border-emerald-600"
          >
            <h2 className="text-lg font-semibold">{event.name}</h2>
            <p className="text-sm text-emerald-400">{formatDate(event.startsAt)}</p>
            <p className="text-sm text-slate-400">{event.venue}</p>
            <p className="mt-2 text-sm text-slate-300">{event.description}</p>
          </Link>
        </li>
      ))}
    </ul>
  );
}
