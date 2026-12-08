import type { ApiError } from "../api/client";
import type { PaymentMethod } from "../api/types";

/**
 * One purchase and its Idempotency-Key. It is saved before the request is sent and removed only once the server has
 * given a definite answer, so a retry (even after a page reload) reuses the key and cannot charge twice.
 */
export interface PendingPayment {
  key: string;
  eventId: number;
  seatIds: number[];
  paymentMethod: PaymentMethod;
}

const storageKey = (userId: number, eventId: number) => `ticketrush.payment.${userId}.${eventId}`;

export function newPayment(eventId: number, seatIds: number[], paymentMethod: PaymentMethod): PendingPayment {
  return { key: crypto.randomUUID(), eventId, seatIds: [...seatIds].sort((a, b) => a - b), paymentMethod };
}

export function loadPending(userId: number, eventId: number): PendingPayment | null {
  try {
    return JSON.parse(localStorage.getItem(storageKey(userId, eventId)) ?? "null");
  } catch {
    return null;
  }
}

export function savePending(userId: number, payment: PendingPayment) {
  localStorage.setItem(storageKey(userId, payment.eventId), JSON.stringify(payment));
}

export function clearPending(userId: number, eventId: number) {
  localStorage.removeItem(storageKey(userId, eventId));
}

/**
 * Does this error settle the purchase, so that its key can be thrown away? When in doubt the answer is no: keeping a
 * key too long is harmless, dropping it too early can charge twice.
 */
export function settlesPayment(error: ApiError, isRetry: boolean): boolean {
  switch (error.status) {
    case 400:
    case 402: // declined
    case 404:
    case 422:
      return true;
    case 409: // with Retry-After the earlier request is still running
      return error.retryAfterSeconds === undefined;
    case 401:
    case 403:
    case 429: // turned away before processing, which says nothing about an earlier attempt
      return !isRetry;
    default: // no answer, 5xx, payment timeout: the money may have moved
      return false;
  }
}
