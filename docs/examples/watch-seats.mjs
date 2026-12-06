// Prints live seat updates for one event. Needs Node 22+ (built-in WebSocket) and the API running.
// Usage: node docs/examples/watch-seats.mjs [eventId] [baseUrl]
const eventId = process.argv[2] ?? "1";
const base = (process.argv[3] ?? "ws://localhost:8080").replace(/^http/, "ws");

const NUL = "\0";
const ws = new WebSocket(`${base}/ws`);

ws.onopen = () => {
  ws.send(`CONNECT\naccept-version:1.2\nheart-beat:10000,10000\n\n${NUL}`);
};

ws.onmessage = (event) => {
  const text = String(event.data);
  if (text.trim() === "") return; // heartbeat
  const [head, ...rest] = text.split("\n\n");
  const command = head.split("\n")[0];
  const body = rest.join("\n\n").replace(NUL, "");
  if (command === "CONNECTED") {
    console.log(`connected, watching event ${eventId}`);
    ws.send(`SUBSCRIBE\nid:0\ndestination:/topic/events/${eventId}/seats\n\n${NUL}`);
  } else if (command === "MESSAGE") {
    const update = JSON.parse(body);
    console.log(`${new Date().toISOString()} seat ${update.seatId} -> ${update.status}` +
      (update.expiresAt ? ` (hold expires ${update.expiresAt})` : ""));
  } else if (command === "ERROR") {
    console.error(`server error: ${head}`);
  }
};

ws.onclose = () => console.log("closed");
ws.onerror = () => console.error("websocket error: is the API running?");
