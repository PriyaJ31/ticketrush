import type { QueuePlace } from "../api/types";

export function WaitingRoomPanel({ place, onJoin }: { place: QueuePlace; onJoin(): void }) {
  if (place.status === "NOT_REQUIRED" || place.status === "ADMITTED") return null;
  return (
    <section className="rounded-lg border border-amber-700 bg-amber-950/40 p-4" aria-live="polite">
      {place.status === "WAITING" ? (
        <>
          <h2 className="font-semibold">You are in the queue</h2>
          <p className="mt-1 text-sm text-slate-300">
            Position {place.position}, about {place.estimatedWaitSeconds}s to go. This page updates by itself.
          </p>
        </>
      ) : (
        <>
          <h2 className="font-semibold">High demand: join the queue to pick seats</h2>
          <button type="button" onClick={onJoin} className="mt-2 rounded bg-amber-500 px-4 py-2 text-slate-950">
            Join the queue
          </button>
        </>
      )}
    </section>
  );
}
