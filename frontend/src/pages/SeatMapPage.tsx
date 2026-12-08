import { useEffect, useState } from "react";
import { Link, useNavigate, useParams } from "react-router";
import { toApiError, type ApiError } from "../api/client";
import { getEvent, holdSeat, releaseSeat } from "../api/endpoints";
import type { Booking, Seat, TicketEvent } from "../api/types";
import { useAuth } from "../auth/AuthContext";
import { CheckoutPanel } from "../components/CheckoutPanel";
import { SeatGrid } from "../components/SeatGrid";
import { WaitingRoomPanel } from "../components/WaitingRoomPanel";
import { useNow } from "../hooks/useNow";
import { useSeatMap } from "../hooks/useSeatMap";
import { useWaitingRoom } from "../hooks/useWaitingRoom";
import { formatDate } from "../lib/format";
import { activeHolds, loadHolds, saveHolds, type MyHolds } from "../lib/holds";

/** Same limit as the booking API. */
const MAX_SEATS = 6;

export function SeatMapPage() {
  const eventId = Number(useParams().eventId);
  const { session } = useAuth();
  // A fresh component per event and user, so no state carries over from one to the other.
  return <EventSeats key={`${eventId}.${session?.user.id}`} eventId={eventId} />;
}

function EventSeats({ eventId }: { eventId: number }) {
  const { session } = useAuth();
  const navigate = useNavigate();
  const userId = session?.user.id;

  const [event, setEvent] = useState<TicketEvent | null>(null);
  const [holds, setHolds] = useState<MyHolds>(() => (userId ? loadHolds(userId, eventId) : {}));
  const [message, setMessage] = useState<string | null>(null);
  const [confirmed, setConfirmed] = useState<Booking | null>(null);
  const { seats, live, error, refresh } = useSeatMap(eventId);
  const queue = useWaitingRoom(session?.token, eventId);
  const now = useNow();

  useEffect(() => {
    getEvent(eventId)
      .then(setEvent)
      .catch((e) => setMessage(toApiError(e).message));
  }, [eventId]);

  useEffect(() => {
    if (userId) saveHolds(userId, eventId, holds);
  }, [userId, eventId, holds]);

  const current = activeHolds(holds, now);
  const mySeats = (seats ?? []).filter((s) => current[s.id] !== undefined && s.status !== "BOOKED");
  const millisLeft = mySeats.length ? Math.min(...mySeats.map((s) => current[s.id])) - now : 0;

  const forget = (seatIds: number[]) =>
    setHolds((previous) =>
      Object.fromEntries(Object.entries(previous).filter(([id]) => !seatIds.includes(Number(id)))),
    );

  async function toggle(seat: Seat) {
    if (!session) {
      navigate("/login", { state: { from: `/events/${eventId}` } });
      return;
    }
    setMessage(null);
    setConfirmed(null);
    const mine = current[seat.id] !== undefined;
    try {
      if (mine) {
        await releaseSeat(session.token, eventId, seat.id);
        forget([seat.id]);
      } else if (queue.place && !queue.canHold) {
        setMessage("Join the queue and wait for your turn before picking seats.");
      } else if (mySeats.length >= MAX_SEATS) {
        setMessage(`You can book at most ${MAX_SEATS} seats at once.`);
      } else {
        const hold = await holdSeat(session.token, eventId, seat.id);
        setHolds((previous) => ({ ...previous, [seat.id]: Date.parse(hold.expiresAt) }));
      }
    } catch (e) {
      const failure = toApiError(e);
      setMessage(failure.message);
      if (failure.status === 403) void queue.refresh();
      if (failure.status === 409) {
        if (mine) forget([seat.id]);
        void refresh();
      }
    }
  }

  function booked(booking: Booking) {
    forget(booking.seats.map((s) => s.seatId));
    setConfirmed(booking);
    void refresh();
  }

  function paymentFailed(failure: ApiError, seatIds: number[]) {
    // 409 means the seats are no longer ours. After a decline we still hold them and can try again.
    if (failure.status === 409) forget(seatIds);
    void refresh();
  }

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-end justify-between gap-2">
        <div>
          <h1 className="text-xl font-semibold">{event?.name ?? "Loading..."}</h1>
          {event && (
            <p className="text-sm text-slate-400">
              {event.venue}, {formatDate(event.startsAt)}
            </p>
          )}
        </div>
        <span className={`text-xs ${live ? "text-emerald-400" : "text-amber-400"}`}>
          {live ? "Live" : "Reconnecting..."}
        </span>
      </div>

      {confirmed && (
        <p role="status" className="rounded bg-emerald-950 p-3 text-emerald-200">
          Booking #{confirmed.id} confirmed. See it in <Link to="/bookings" className="underline">My bookings</Link>.
        </p>
      )}
      {(message ?? error ?? queue.error) && (
        <p role="alert" className="rounded bg-rose-950 p-3 text-sm text-rose-200">
          {message ?? error ?? queue.error}
        </p>
      )}
      {queue.place && (
        <WaitingRoomPanel
          place={queue.place}
          onJoin={() => {
            setMessage(null); // an earlier "join the queue first" warning no longer applies
            void queue.join();
          }}
        />
      )}

      <div className="grid gap-6 lg:grid-cols-[1fr_18rem]">
        {seats ? (
          <SeatGrid
            seats={seats}
            mine={new Set(mySeats.map((s) => s.id))}
            onToggle={(seat) => void toggle(seat)}
          />
        ) : (
          <p className="text-slate-400">Loading seats...</p>
        )}
        <aside>
          {session ? (
            <CheckoutPanel
              token={session.token}
              userId={session.user.id}
              eventId={eventId}
              seats={mySeats}
              millisLeft={millisLeft}
              onBooked={booked}
              onFailed={paymentFailed}
            />
          ) : (
            <p className="text-sm text-slate-400">Click a seat to log in and book.</p>
          )}
        </aside>
      </div>
    </div>
  );
}
