import { useState, type FormEvent } from "react";
import { useLocation, useNavigate } from "react-router";
import { toApiError } from "../api/client";
import { useAuth } from "../auth/AuthContext";

const FIELD = "mt-1 w-full rounded bg-slate-800 p-2";

export function LoginPage() {
  const { login, register } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [creating, setCreating] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    const text = (name: string) => String(form.get(name) ?? "");
    setBusy(true);
    setError(null);
    try {
      if (creating) await register(text("email"), text("password"), text("fullName"));
      else await login(text("email"), text("password"));
      navigate((location.state as { from?: string } | null)?.from ?? "/", { replace: true });
    } catch (e) {
      setError(toApiError(e).message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="mx-auto max-w-sm">
      <h1 className="text-lg font-semibold">{creating ? "Create an account" : "Log in"}</h1>
      <form onSubmit={submit} className="mt-4 space-y-3 text-sm">
        {creating && (
          <label className="block">
            Full name
            <input name="fullName" required maxLength={100} autoComplete="name" className={FIELD} />
          </label>
        )}
        <label className="block">
          Email
          <input name="email" type="email" required autoComplete="email" className={FIELD} />
        </label>
        <label className="block">
          Password
          <input
            name="password"
            type="password"
            required
            minLength={creating ? 8 : undefined}
            maxLength={72}
            autoComplete={creating ? "new-password" : "current-password"}
            className={FIELD}
          />
        </label>
        {error && (
          <p role="alert" className="rounded bg-rose-950 p-2 text-rose-200">
            {error}
          </p>
        )}
        <button disabled={busy} className="w-full rounded bg-emerald-500 px-4 py-2 font-medium text-slate-950">
          {creating ? "Sign up" : "Log in"}
        </button>
      </form>
      <button type="button" onClick={() => setCreating(!creating)} className="mt-3 text-sm text-emerald-400">
        {creating ? "I already have an account" : "Create an account"}
      </button>
    </div>
  );
}
