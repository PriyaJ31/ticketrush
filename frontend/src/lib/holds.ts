/** Seats this user holds for one event: seat id to expiry (epoch millis). */
export type MyHolds = Record<number, number>;

const storageKey = (userId: number, eventId: number) => `ticketrush.holds.${userId}.${eventId}`;

export function activeHolds(holds: MyHolds, now: number): MyHolds {
  return Object.fromEntries(Object.entries(holds).filter(([, until]) => until > now));
}

// The public seat map says a seat is held but not by whom, so remember our own holds across page reloads.
export function loadHolds(userId: number, eventId: number, now = Date.now()): MyHolds {
  try {
    return activeHolds(JSON.parse(localStorage.getItem(storageKey(userId, eventId)) ?? "{}"), now);
  } catch {
    return {};
  }
}

export function saveHolds(userId: number, eventId: number, holds: MyHolds) {
  localStorage.setItem(storageKey(userId, eventId), JSON.stringify(holds));
}
