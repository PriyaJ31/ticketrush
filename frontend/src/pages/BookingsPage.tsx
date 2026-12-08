import { useEffect, useState } from "react";
import { Link, Navigate } from "react-router";
import { toApiError } from "../api/client";
import { listBookings, listEvents } from "../api/endpoints";
import type { Booking, TicketEvent } from "../api/types";
import { useAuth } from "../auth/AuthContext";
import { formatDate, formatPrice } from "../lib/format";

export function BookingsPage() {
  const { session } = useAuth();
  const token = session?.token;
  const [data, setData] = useState<{ bookings: Booking[]; events: TicketEvent[] } | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!token) return;
    Promise.all([listBookings(token), listEvents()])
      .then(([bookings, events]) => setData({ bookings, events }))
      .catch((e) => setError(toApiError(e).message));
  }, [token]);

  if (!session) return <Navigate to="/login" replace state={{ from: "/bookings" }} />;
  if (error) return <p role="alert">{error}</p>;
  if (!data) return <p className="text-slate-400">Loading your bookings...</p>;
  if (data.bookings.length === 0) {
    return (
      <p>
        No bookings yet. <Link to="/" className="text-emerald-400">Find an event</Link>.
      </p>
    );
  }

  return (
    <ul className="space-y-3">
      {data.bookings.map((booking) => {
        const event = data.events.find((e) => e.id === booking.eventId);
        return (
          <li key={booking.id} className="rounded-lg border border-slate-800 bg-slate-900 p-4">
            <div className="flex justify-between gap-4">
              <h2 className="font-semibold">{event?.name ?? `Event ${booking.eventId}`}</h2>
              <span>{formatPrice(booking.totalCents)}</span>
            </div>
            {event && <p className="text-sm text-emerald-400">{formatDate(event.startsAt)}</p>}
            <p className="text-sm text-slate-300">
              Seats {booking.seats.map((s) => `${s.row}${s.number}`).join(", ")}
            </p>
            <p className="text-xs text-slate-500">
              Booking #{booking.id}, made {formatDate(booking.createdAt)}
            </p>
          </li>
        );
      })}
    </ul>
  );
}
