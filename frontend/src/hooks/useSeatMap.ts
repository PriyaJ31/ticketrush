import { Client } from "@stomp/stompjs";
import { useCallback, useEffect, useReducer, useRef, useState } from "react";
import { toApiError } from "../api/client";
import { listSeats } from "../api/endpoints";
import { initialSeatState, seatReducer } from "../lib/seatState";

const RESYNC_MILLIS = 30_000;

function webSocketUrl() {
  const scheme = window.location.protocol === "https:" ? "wss" : "ws";
  return `${scheme}://${window.location.host}/ws`;
}

/** The live seat map of one event. Mount a new component per event (use a key), since state is not reset. */
export function useSeatMap(eventId: number) {
  const [state, dispatch] = useReducer(seatReducer, initialSeatState);
  const [live, setLive] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const latestFetch = useRef(0);

  const refresh = useCallback(async () => {
    const fetchNumber = ++latestFetch.current;
    dispatch({ type: "fetchStarted" });
    try {
      const seats = await listSeats(eventId);
      // A slower, older response must not overwrite a newer one.
      dispatch(fetchNumber === latestFetch.current ? { type: "snapshot", seats } : { type: "fetchEnded" });
      setError(null);
    } catch (e) {
      dispatch({ type: "fetchEnded" });
      setError(toApiError(e).message);
    }
  }, [eventId]);

  useEffect(() => {
    // Load right away so the page works even if the WebSocket cannot connect.
    void refresh();
    const client = new Client({ brokerURL: webSocketUrl(), reconnectDelay: 3000 });
    client.onConnect = () => {
      client.subscribe(`/topic/events/${eventId}/seats`, (message) =>
        dispatch({ type: "update", update: JSON.parse(message.body) }),
      );
      setLive(true);
      // Reload after subscribing: anything that changed while we were not listening is picked up here.
      void refresh();
    };
    client.onWebSocketClose = () => setLive(false);
    client.activate();

    const resync = setInterval(() => void refresh(), RESYNC_MILLIS);
    const expiry = setInterval(() => dispatch({ type: "expire", now: Date.now() }), 1000);
    return () => {
      clearInterval(resync);
      clearInterval(expiry);
      void client.deactivate();
    };
  }, [eventId, refresh]);

  return { seats: state.seats, live, error, refresh };
}
