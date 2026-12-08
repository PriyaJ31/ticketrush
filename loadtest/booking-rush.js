// Many users, few seats. Each iteration is a different user: look at the seat map, hold a free seat, pay.
// Run it through run.sh, which prepares users and a fresh event and checks the database afterwards.
import { check, sleep } from "k6";
import { SharedArray } from "k6/data";
import exec from "k6/execution";
import http from "k6/http";
import { Counter } from "k6/metrics";

const BASE = __ENV.BASE_URL || "http://host.docker.internal:8080";
const EVENT_ID = Number(__ENV.EVENT_ID);
const USERS = Number(__ENV.USERS || 5000);
const VUS = Number(__ENV.VUS || USERS); // how many are active at the same moment
const THINK_SECONDS = Number(__ENV.THINK_SECONDS || 1); // pause between holding and paying, 0..this
const HOLD_ATTEMPTS = Number(__ENV.HOLD_ATTEMPTS || 5);
const DECLINE_RATIO = 0.05;
const REPLAY_RATIO = 0.1; // share of successful buyers who send the same payment again

const tokens = new SharedArray("tokens", () => JSON.parse(open("./.tokens.json")));

const booked = new Counter("outcome_booked");
const soldOut = new Counter("outcome_sold_out");
const gaveUp = new Counter("outcome_no_hold_after_retries");
const declined = new Counter("outcome_payment_declined");
const lost = new Counter("outcome_refused_at_payment");
const holdConflicts = new Counter("hold_conflicts");
const unexpected = new Counter("unexpected_responses");

export const options = {
  scenarios: {
    rush: { executor: "shared-iterations", vus: VUS, iterations: USERS, maxDuration: "15m" },
  },
  thresholds: {
    checks: ["rate==1"],
    unexpected_responses: ["count==0"],
    // Always-true thresholds, only there to print latency per endpoint in the summary.
    "http_req_duration{name:seat-map}": ["max>=0"],
    "http_req_duration{name:hold}": ["max>=0"],
    "http_req_duration{name:book}": ["max>=0"],
  },
  summaryTrendStats: ["avg", "med", "p(95)", "p(99)", "max"],
};

// 409 (someone else got the seat) and 402 (declined card) are correct answers, not failures.
const EXPECTED = [200, 201, 204, 402, 409];
http.setResponseCallback(http.expectedStatuses(...EXPECTED));

function send(method, path, name, token, body, headers = {}) {
  const response = http.request(method, BASE + path, body ? JSON.stringify(body) : null, {
    tags: { name },
    timeout: "60s",
    headers: {
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...(body ? { "Content-Type": "application/json" } : {}),
      ...headers,
    },
  });
  if (!EXPECTED.includes(response.status)) {
    unexpected.add(1, { status: String(response.status), endpoint: name });
    // Status 0 means no HTTP answer at all (connection refused, reset or timed out).
    console.warn(`UNEXPECTED ${name} status=${response.status} ${response.error || String(response.body).slice(0, 160)}`);
  }
  return response;
}

export default function () {
  const user = exec.scenario.iterationInTest;
  const token = tokens[user];
  sleep(Math.random() * 2); // not all in the very same millisecond

  let seatId = null;
  for (let attempt = 0; attempt < HOLD_ATTEMPTS && seatId === null; attempt++) {
    const map = send("GET", `/api/events/${EVENT_ID}/seats`, "seat-map", null);
    if (map.status !== 200) return;
    const free = map.json().filter((s) => s.status === "AVAILABLE");
    if (free.length === 0) {
      soldOut.add(1);
      return;
    }
    const choice = free[Math.floor(Math.random() * free.length)].id;
    const hold = send("POST", `/api/events/${EVENT_ID}/seats/${choice}/hold`, "hold", token);
    if (hold.status === 200) seatId = choice;
    else if (hold.status === 409) holdConflicts.add(1);
  }
  if (seatId === null) {
    gaveUp.add(1);
    return;
  }

  sleep(Math.random() * THINK_SECONDS);

  const decline = Math.random() < DECLINE_RATIO;
  const order = { eventId: EVENT_ID, seatIds: [seatId], paymentMethod: decline ? "tok_decline" : "tok_success" };
  const key = { "Idempotency-Key": `rush-${EVENT_ID}-${user}` };
  const result = send("POST", "/api/bookings", "book", token, order, key);

  if (result.status === 402) {
    declined.add(1);
    send("DELETE", `/api/events/${EVENT_ID}/seats/${seatId}/hold`, "release", token);
  } else if (result.status === 409) {
    lost.add(1);
  } else if (result.status === 201) {
    booked.add(1);
    if (Math.random() < REPLAY_RATIO) {
      const again = send("POST", "/api/bookings", "book-replay", token, order, key);
      check(again, {
        "a repeated payment returns the same booking": (r) => r.status === 201 && r.json("id") === result.json("id"),
        "and is marked as a replay": (r) => r.headers["Idempotent-Replayed"] === "true",
      });
    }
  }
}
