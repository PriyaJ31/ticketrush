import { useCallback, useEffect, useState } from "react";
import { toApiError } from "../api/client";
import { joinQueue, queuePlace } from "../api/endpoints";
import type { QueuePlace } from "../api/types";

/** This user's place in an event's queue. {@code place} stays null while logged out or still loading. */
export function useWaitingRoom(token: string | undefined, eventId: number) {
  const [place, setPlace] = useState<QueuePlace | null>(null);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(
    async (call: typeof queuePlace) => {
      if (!token) return setPlace(null);
      try {
        setPlace(await call(token, eventId));
        setError(null);
      } catch (e) {
        setError(toApiError(e).message);
      }
    },
    [token, eventId],
  );

  const refresh = useCallback(() => load(queuePlace), [load]);
  const join = useCallback(() => load(joinQueue), [load]);

  useEffect(() => {
    void refresh();
  }, [refresh]);

  // Poll quickly while queueing, and slowly once admitted to notice when the pass runs out.
  useEffect(() => {
    const delay = place?.status === "WAITING" ? 2000 : place?.status === "ADMITTED" ? 15_000 : null;
    if (delay === null) return;
    const timer = setInterval(() => void refresh(), delay);
    return () => clearInterval(timer);
  }, [place?.status, refresh]);

  const canHold = place?.status === "NOT_REQUIRED" || place?.status === "ADMITTED";
  return { place, canHold, error, join, refresh };
}
