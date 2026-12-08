import { useState } from "react";
import { toApiError, type ApiError } from "../api/client";
import { createBooking } from "../api/endpoints";
import type { Booking, PaymentMethod, Seat } from "../api/types";
import { formatCountdown, formatPrice } from "../lib/format";
import { clearPending, loadPending, newPayment, savePending, settlesPayment, type PendingPayment } from "../lib/payment";

interface Props {
  token: string;
  userId: number;
  eventId: number;
  /** Seats this user currently holds. */
  seats: Seat[];
  /** Time left on the hold that runs out first. */
  millisLeft: number;
  onBooked(booking: Booking): void;
  /** The purchase definitely failed. */
  onFailed(error: ApiError, seatIds: number[]): void;
}

export function CheckoutPanel({ token, userId, eventId, seats, millisLeft, onBooked, onFailed }: Props) {
  const [method, setMethod] = useState<PaymentMethod>("tok_success");
  const [pending, setPending] = useState<PendingPayment | null>(() => loadPending(userId, eventId));
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function pay(payment: PendingPayment, isRetry: boolean) {
    // Saved before sending: if the page is closed mid-request, the key is still there for the retry.
    savePending(userId, payment);
    setBusy(true);
    setError(null);
    try {
      const { key, ...body } = payment;
      const booking = await createBooking(token, key, body);
      clearPending(userId, eventId);
      setPending(null);
      onBooked(booking);
    } catch (e) {
      const failure = toApiError(e);
      // A provider timeout (504) needs no extra message: the retry notice below already explains it.
      setError(failure.status === 504 ? null : failure.message);
      if (settlesPayment(failure, isRetry)) {
        clearPending(userId, eventId);
        setPending(null);
        onFailed(failure, payment.seatIds);
      } else {
        setPending(payment);
      }
    } finally {
      setBusy(false);
    }
  }

  if (!pending && seats.length === 0 && !error) return null;
  const total = seats.reduce((sum, s) => sum + s.priceCents, 0);

  return (
    <section className="rounded-lg border border-slate-700 bg-slate-900 p-4">
      <h2 className="font-semibold">Checkout</h2>

      {error && (
        <p role="alert" className="mt-2 rounded bg-rose-950 p-2 text-sm text-rose-200">
          {error}
        </p>
      )}

      {pending && !busy ? (
        <div className="mt-3 text-sm">
          <p>
            We do not know yet whether your last payment went through. Retrying is safe: you will not be charged twice.
          </p>
          <button
            type="button"
            onClick={() => void pay(pending, true)}
            className="mt-3 w-full rounded bg-emerald-500 px-4 py-2 font-medium text-slate-950"
          >
            Retry payment
          </button>
        </div>
      ) : seats.length > 0 || busy ? (
        <>
          <ul className="mt-3 space-y-1 text-sm">
            {seats.map((s) => (
              <li key={s.id} className="flex justify-between">
                <span>
                  Row {s.row}, seat {s.number}
                </span>
                <span>{formatPrice(s.priceCents)}</span>
              </li>
            ))}
          </ul>
          <p className="mt-2 flex justify-between border-t border-slate-700 pt-2 font-medium">
            <span>Total</span>
            <span>{formatPrice(total)}</span>
          </p>
          {seats.length > 0 && (
            <p className="mt-1 text-sm text-amber-300">Seats reserved for {formatCountdown(millisLeft)}</p>
          )}
          <label className="mt-3 block text-sm text-slate-400">
            Test card
            <select
              value={method}
              onChange={(e) => setMethod(e.target.value as PaymentMethod)}
              className="mt-1 w-full rounded bg-slate-800 p-2 text-slate-100"
            >
              <option value="tok_success">Payment succeeds</option>
              <option value="tok_decline">Card is declined</option>
              <option value="tok_timeout">Provider times out</option>
            </select>
          </label>
          <button
            type="button"
            disabled={busy || seats.length === 0}
            onClick={() => void pay(newPayment(eventId, seats.map((s) => s.id), method), false)}
            className="mt-3 w-full rounded bg-emerald-500 px-4 py-2 font-medium text-slate-950 disabled:opacity-50"
          >
            {busy ? "Processing..." : `Pay ${formatPrice(total)}`}
          </button>
          <p className="mt-2 text-xs text-slate-500">Mock payments only. No real money or card details.</p>
        </>
      ) : null}
    </section>
  );
}
