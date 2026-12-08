import { request } from "./client";
import type { Booking, Hold, PaymentMethod, QueuePlace, Seat, TicketEvent, User } from "./types";

export const login = (email: string, password: string) =>
  request<{ accessToken: string }>("/api/auth/login", { method: "POST", body: { email, password } });

export const register = (email: string, password: string, fullName: string) =>
  request<User>("/api/auth/register", { method: "POST", body: { email, password, fullName } });

export const me = (token: string) => request<User>("/api/auth/me", { token });

export const listEvents = () => request<TicketEvent[]>("/api/events");

export const getEvent = (eventId: number) => request<TicketEvent>(`/api/events/${eventId}`);

// Public and sent without a token, so refreshing the map does not use up the user's rate limit.
export const listSeats = (eventId: number) => request<Seat[]>(`/api/events/${eventId}/seats`);

export const holdSeat = (token: string, eventId: number, seatId: number) =>
  request<Hold>(`/api/events/${eventId}/seats/${seatId}/hold`, { method: "POST", token });

export const releaseSeat = (token: string, eventId: number, seatId: number) =>
  request<void>(`/api/events/${eventId}/seats/${seatId}/hold`, { method: "DELETE", token });

export const createBooking = (
  token: string,
  idempotencyKey: string,
  body: { eventId: number; seatIds: number[]; paymentMethod: PaymentMethod },
) =>
  request<Booking>("/api/bookings", {
    method: "POST",
    token,
    body,
    headers: { "Idempotency-Key": idempotencyKey },
  });

export const listBookings = (token: string) => request<Booking[]>("/api/bookings", { token });

export const joinQueue = (token: string, eventId: number) =>
  request<QueuePlace>(`/api/events/${eventId}/waiting-room`, { method: "POST", token });

export const queuePlace = (token: string, eventId: number) =>
  request<QueuePlace>(`/api/events/${eventId}/waiting-room`, { token });
