import { describe, expect, it } from "vitest";
import type { Seat, SeatStatus } from "../api/types";
import { initialSeatState, seatReducer, type SeatAction, type SeatState } from "./seatState";

const seat = (id: number, status: SeatStatus = "AVAILABLE"): Seat => ({
  id,
  row: "A",
  number: id,
  priceCents: 5000,
  status,
});

const update = (seatId: number, status: SeatStatus, expiresAt: string | null = null): SeatAction => ({
  type: "update",
  update: { eventId: 1, seatId, status, expiresAt },
});

const run = (...actions: SeatAction[]): SeatState => actions.reduce(seatReducer, initialSeatState);

const loaded = (...seats: Seat[]): SeatAction[] => [{ type: "fetchStarted" }, { type: "snapshot", seats }];

const statuses = (state: SeatState) => state.seats?.map((s) => s.status);

describe("seatReducer", () => {
  it("applies a live update to the loaded map", () => {
    const state = run(...loaded(seat(1), seat(2)), update(2, "BOOKED"));
    expect(statuses(state)).toEqual(["AVAILABLE", "BOOKED"]);
  });

  it("replays updates that arrived while an older snapshot was still loading", () => {
    const state = run({ type: "fetchStarted" }, update(1, "BOOKED"), { type: "snapshot", seats: [seat(1)] });
    expect(statuses(state)).toEqual(["BOOKED"]);
    expect(state.buffered).toEqual([]);
  });

  it("keeps buffered updates until the last overlapping fetch ends", () => {
    const state = run(
      ...loaded(seat(1)),
      { type: "fetchStarted" },
      { type: "fetchStarted" },
      update(1, "BOOKED"),
      { type: "fetchEnded" },
      { type: "snapshot", seats: [seat(1)] },
    );
    expect(statuses(state)).toEqual(["BOOKED"]);
  });

  it("never un-books a seat because of a late message", () => {
    const state = run(...loaded(seat(1, "BOOKED")), update(1, "AVAILABLE"));
    expect(statuses(state)).toEqual(["BOOKED"]);
  });

  it("frees a held seat once its hold has expired, and not before", () => {
    const expiresAt = "2030-01-01T10:00:00Z";
    const held = run(...loaded(seat(1)), update(1, "HELD", expiresAt));

    const before = seatReducer(held, { type: "expire", now: Date.parse(expiresAt) - 1 });
    const after = seatReducer(held, { type: "expire", now: Date.parse(expiresAt) });

    expect(statuses(before)).toEqual(["HELD"]);
    expect(statuses(after)).toEqual(["AVAILABLE"]);
  });
});
