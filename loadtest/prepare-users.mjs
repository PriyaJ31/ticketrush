// Creates (or reuses) the load-test accounts and saves one access token per user to .tokens.json.
// Done outside k6 so that 5000 slow password hashes are not part of the measured test.
// Usage: node prepare-users.mjs <count> [baseUrl]
import { existsSync, readFileSync, statSync, writeFileSync } from "node:fs";

const count = Number(process.argv[2] ?? 5000);
const base = process.argv[3] ?? "http://localhost:8080";
const file = new URL(".tokens.json", import.meta.url);
// Throwaway local accounts that own nothing but load-test bookings.
const password = process.env.LOADTEST_PASSWORD ?? "load-test-only-password";

const post = (path, body) =>
  fetch(base + path, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) });

async function token(i) {
  const email = `loadtest-${i}@example.com`;
  await post("/api/auth/register", { email, password, fullName: `Load Test ${i}` }); // 409 if it already exists
  const response = await post("/api/auth/login", { email, password });
  if (!response.ok) throw new Error(`login failed for ${email}: ${response.status}`);
  return (await response.json()).accessToken;
}

// Reuse recent tokens if they are still accepted (they expire after JWT_TTL_MINUTES, 60 by default).
if (existsSync(file) && Date.now() - statSync(file).mtimeMs < 20 * 60_000) {
  const saved = JSON.parse(readFileSync(file, "utf8"));
  if (saved.length >= count) {
    const check = await fetch(base + "/api/auth/me", { headers: { Authorization: `Bearer ${saved[0]}` } });
    if (check.ok) {
      console.log(`Reusing ${saved.length} saved tokens`);
      process.exit(0);
    }
  }
}

const tokens = new Array(count);
let next = 0;
let done = 0;
await Promise.all(
  Array.from({ length: 16 }, async () => {
    while (next < count) {
      const i = next++;
      tokens[i] = await token(i);
      if (++done % 1000 === 0) console.log(`  ${done}/${count} users ready`);
    }
  }),
);
writeFileSync(file, JSON.stringify(tokens), { mode: 0o600 });
console.log(`Saved ${count} tokens`);
