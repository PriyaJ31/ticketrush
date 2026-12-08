/** An error answer from the API, or status 0 when no answer arrived at all. */
export class ApiError extends Error {
  readonly status: number;
  readonly retryAfterSeconds?: number;

  constructor(status: number, message: string, retryAfterSeconds?: number) {
    super(message);
    this.name = "ApiError";
    this.status = status;
    this.retryAfterSeconds = retryAfterSeconds;
  }
}

export function toApiError(error: unknown): ApiError {
  if (error instanceof ApiError) return error;
  return new ApiError(0, error instanceof Error ? error.message : "Something went wrong");
}

let onUnauthorized: () => void = () => {};

/** Called when a request that carried a token is rejected, which means the session has expired. */
export function setUnauthorizedHandler(handler: () => void) {
  onUnauthorized = handler;
}

interface Options {
  method?: "GET" | "POST" | "DELETE";
  token?: string;
  body?: unknown;
  headers?: Record<string, string>;
}

export async function request<T>(path: string, options: Options = {}): Promise<T> {
  const headers: Record<string, string> = { ...options.headers };
  if (options.token) headers.Authorization = `Bearer ${options.token}`;
  if (options.body !== undefined) headers["Content-Type"] = "application/json";

  let response: Response;
  try {
    response = await fetch(path, {
      method: options.method ?? "GET",
      headers,
      body: options.body === undefined ? undefined : JSON.stringify(options.body),
    });
  } catch {
    throw new ApiError(0, "Could not reach the server. Check your connection and try again.");
  }

  if (!response.ok) {
    if (response.status === 401 && options.token) onUnauthorized();
    const body = await response.json().catch(() => null);
    const details: string[] = (body?.fieldErrors ?? []).map(
      (f: { field: string; message: string }) => `${f.field}: ${f.message}`,
    );
    const message = [body?.message ?? `Request failed (${response.status})`, ...details].join(". ");
    const retryAfter = response.headers.get("Retry-After");
    throw new ApiError(response.status, message, retryAfter === null ? undefined : Number(retryAfter));
  }

  return response.status === 204 ? (undefined as T) : ((await response.json()) as T);
}
