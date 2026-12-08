import type { Seat, SeatUpdate } from "../api/types";

/**
 * The seat map is built from two sources: snapshots (GET) and live updates (WebSocket). An update can arrive while
 * a snapshot is on its way, and that snapshot may be older than the update, so updates received during a fetch are
 * kept and replayed on top of it.
 */
export interface SeatState {
  seats: Seat[] | null;
  /** When each HELD seat becomes free again (epoch millis). Expiry is not broadcast, so clients track it. */
  heldUntil: Record<number, number>;
  inFlight: number;
  buffered: SeatUpdate[];
}

export type SeatAction =
  | { type: "fetchStarted" }
  | { type: "fetchEnded" }
  | { type: "snapshot"; seats: Seat[] }
  | { type: "update"; update: SeatUpdate }
  | { type: "expire"; now: number };

export const initialSeatState: SeatState = { seats: null, heldUntil: {}, inFlight: 0, buffered: [] };

function applyUpdate(state: SeatState, update: SeatUpdate): SeatState {
  if (state.seats === null) return state;
  const seat = state.seats.find((s) => s.id === update.seatId);
  // Booked is final (there is no cancellation), so a late HELD or AVAILABLE must not undo it.
  if (!seat || seat.status === "BOOKED") return state;

  const heldUntil = { ...state.heldUntil };
  if (update.status === "HELD" && update.expiresAt) {
    heldUntil[update.seatId] = Date.parse(update.expiresAt);
  } else {
    delete heldUntil[update.seatId];
  }
  const seats = state.seats.map((s) => (s.id === update.seatId ? { ...s, status: update.status } : s));
  return { ...state, seats, heldUntil };
}

function endFetch(state: SeatState): SeatState {
  const inFlight = Math.max(0, state.inFlight - 1);
  return { ...state, inFlight, buffered: inFlight === 0 ? [] : state.buffered };
}

export function seatReducer(state: SeatState, action: SeatAction): SeatState {
  switch (action.type) {
    case "fetchStarted":
      return { ...state, inFlight: state.inFlight + 1 };
    case "fetchEnded":
      return endFetch(state);
    case "snapshot": {
      const stillHeld = new Set(action.seats.filter((s) => s.status === "HELD").map((s) => s.id));
      const heldUntil = Object.fromEntries(
        Object.entries(state.heldUntil).filter(([id]) => stillHeld.has(Number(id))),
      );
      const replayed = state.buffered.reduce(applyUpdate, { ...state, seats: action.seats, heldUntil });
      return endFetch(replayed);
    }
    case "update": {
      const next = applyUpdate(state, action.update);
      return state.inFlight > 0 ? { ...next, buffered: [...next.buffered, action.update] } : next;
    }
    case "expire": {
      const expired = Object.entries(state.heldUntil)
        .filter(([, until]) => until <= action.now)
        .map(([id]) => Number(id));
      if (expired.length === 0 || state.seats === null) return state;
      const heldUntil = { ...state.heldUntil };
      expired.forEach((id) => delete heldUntil[id]);
      const seats = state.seats.map((s) =>
        expired.includes(s.id) && s.status === "HELD" ? { ...s, status: "AVAILABLE" as const } : s,
      );
      return { ...state, seats, heldUntil };
    }
  }
}
