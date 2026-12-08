import { beforeEach, describe, expect, it } from "vitest";
import { ApiError } from "../api/client";
import { clearPending, loadPending, newPayment, savePending, settlesPayment } from "./payment";

const error = (status: number, retryAfter?: number) => new ApiError(status, "x", retryAfter);

describe("settlesPayment", () => {
  it.each([400, 402, 404, 409, 422])("drops the key after a final %i", (status) => {
    expect(settlesPayment(error(status), true)).toBe(true);
  });

  it.each([0, 500, 502, 503, 504])("keeps the key when the outcome is unknown (%i)", (status) => {
    expect(settlesPayment(error(status), false)).toBe(false);
  });

  it("keeps the key while the earlier request is still running", () => {
    expect(settlesPayment(error(409, 1), false)).toBe(false);
  });

  it.each([401, 403, 429])("drops the key after %i only if nothing was attempted before", (status) => {
    expect(settlesPayment(error(status), false)).toBe(true);
    expect(settlesPayment(error(status), true)).toBe(false);
  });
});

describe("pending payment storage", () => {
  beforeEach(() => localStorage.clear());

  it("gives each purchase its own key and remembers it until cleared", () => {
    const first = newPayment(1, [3, 2], "tok_success");
    expect(newPayment(1, [3, 2], "tok_success").key).not.toBe(first.key);
    expect(first.seatIds).toEqual([2, 3]);

    savePending(7, first);
    expect(loadPending(7, 1)).toEqual(first);
    expect(loadPending(8, 1)).toBeNull();

    clearPending(7, 1);
    expect(loadPending(7, 1)).toBeNull();
  });
});
