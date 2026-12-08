export type SeatStatus = "AVAILABLE" | "HELD" | "BOOKED";

export interface User {
  id: number;
  email: string;
  fullName: string;
}

export interface TicketEvent {
  id: number;
  name: string;
  venue: string;
  description: string;
  startsAt: string;
}

export interface Seat {
  id: number;
  row: string;
  number: number;
  priceCents: number;
  status: SeatStatus;
}

export interface Hold {
  eventId: number;
  seatId: number;
  expiresAt: string;
}

export interface SeatUpdate {
  eventId: number;
  seatId: number;
  status: SeatStatus;
  expiresAt: string | null;
}

export interface Booking {
  id: number;
  eventId: number;
  status: "CONFIRMED";
  totalCents: number;
  createdAt: string;
  seats: { seatId: number; row: string; number: number; priceCents: number }[];
}

export type QueueStatus = "NOT_REQUIRED" | "NOT_JOINED" | "WAITING" | "ADMITTED";

export interface QueuePlace {
  eventId: number;
  status: QueueStatus;
  position: number | null;
  estimatedWaitSeconds: number | null;
  admissionExpiresAt: string | null;
}

/** Test cards understood by the mock payment provider. */
export type PaymentMethod = "tok_success" | "tok_decline" | "tok_timeout";
