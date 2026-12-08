import { beforeEach, describe, expect, it } from "vitest";
import { formatCountdown } from "./format";
import { loadHolds, saveHolds } from "./holds";

describe("holds", () => {
  beforeEach(() => localStorage.clear());

  it("restores only the holds that have not expired", () => {
    saveHolds(1, 2, { 10: 5_000, 11: 20_000 });
    expect(loadHolds(1, 2, 10_000)).toEqual({ 11: 20_000 });
  });

  it("survives unreadable storage", () => {
    localStorage.setItem("ticketrush.holds.1.2", "not json");
    expect(loadHolds(1, 2)).toEqual({});
  });
});

describe("formatCountdown", () => {
  it("shows minutes and seconds and never goes negative", () => {
    expect(formatCountdown(605_000)).toBe("10:05");
    expect(formatCountdown(600_900)).toBe("10:00");
    expect(formatCountdown(-1)).toBe("0:00");
  });
});
