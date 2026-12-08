import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { Seat } from "../api/types";
import { loadPending } from "../lib/payment";
import { CheckoutPanel } from "./CheckoutPanel";

const seats: Seat[] = [{ id: 5, row: "A", number: 5, priceCents: 18000, status: "HELD" }];

const booking = { id: 9, eventId: 1, status: "CONFIRMED", totalCents: 18000, createdAt: "", seats: [] };

const answer = (status: number, body: unknown, headers: Record<string, string> = {}) =>
  new Response(JSON.stringify(body), { status, headers });

const fetchMock = vi.fn<typeof fetch>();

const sentKeys = () =>
  fetchMock.mock.calls.map(([, init]) => (init?.headers as Record<string, string>)["Idempotency-Key"]);

function renderPanel() {
  const onBooked = vi.fn();
  const onFailed = vi.fn();
  render(
    <CheckoutPanel
      token="t"
      userId={7}
      eventId={1}
      seats={seats}
      millisLeft={60_000}
      onBooked={onBooked}
      onFailed={onFailed}
    />,
  );
  return { onBooked, onFailed };
}

describe("CheckoutPanel", () => {
  beforeEach(() => {
    localStorage.clear();
    vi.stubGlobal("fetch", fetchMock);
  });

  afterEach(() => {
    cleanup();
    fetchMock.mockReset();
    vi.unstubAllGlobals();
  });

  it("retries a timed-out payment with the same key, even after a reload", async () => {
    fetchMock.mockResolvedValueOnce(answer(504, { message: "status unknown" }));
    renderPanel();
    fireEvent.click(screen.getByRole("button", { name: "Pay $180.00" }));
    await screen.findByRole("button", { name: "Retry payment" });

    cleanup(); // the same as closing and reopening the page
    fetchMock.mockResolvedValueOnce(answer(201, booking));
    const { onBooked } = renderPanel();
    fireEvent.click(screen.getByRole("button", { name: "Retry payment" }));

    await vi.waitFor(() => expect(onBooked).toHaveBeenCalled());
    const [first, second] = sentKeys();
    expect(second).toBe(first);
    expect(loadPending(7, 1)).toBeNull();
  });

  it("uses a new key for a new attempt after a decline", async () => {
    fetchMock
      .mockResolvedValueOnce(answer(402, { message: "Card declined" }))
      .mockResolvedValueOnce(answer(201, booking));
    const { onBooked, onFailed } = renderPanel();

    fireEvent.click(screen.getByRole("button", { name: "Pay $180.00" }));
    await screen.findByText("Card declined");
    expect(onFailed).toHaveBeenCalled();
    fireEvent.click(await screen.findByRole("button", { name: "Pay $180.00" }));

    await vi.waitFor(() => expect(onBooked).toHaveBeenCalled());
    const [first, second] = sentKeys();
    expect(second).not.toBe(first);
  });

  it("cannot be paid twice by double clicking", async () => {
    fetchMock.mockReturnValue(new Promise<Response>(() => {}));
    renderPanel();
    const pay = screen.getByRole("button", { name: "Pay $180.00" });

    fireEvent.click(pay);
    fireEvent.click(await screen.findByRole("button", { name: "Processing..." }));

    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it("keeps the key when the server says the request is still running", async () => {
    fetchMock.mockResolvedValueOnce(answer(409, { message: "still being processed" }, { "Retry-After": "1" }));
    const { onFailed } = renderPanel();

    fireEvent.click(screen.getByRole("button", { name: "Pay $180.00" }));

    await screen.findByRole("button", { name: "Retry payment" });
    expect(onFailed).not.toHaveBeenCalled();
    expect(loadPending(7, 1)?.key).toBe(sentKeys()[0]);
  });
});
