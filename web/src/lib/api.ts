/** Error body every API failure uses: {"error": code, "message": text} (docs/CONTRACT.md). */
export class ApiError extends Error {
  readonly status: number
  readonly code: string
  /** Seconds from a Retry-After header (429), if the server sent one. */
  readonly retryAfter: number | null

  constructor(status: number, code: string, message: string, retryAfter: number | null = null) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.retryAfter = retryAfter
  }
}

export async function apiFetch<T>(path: string, init?: RequestInit): Promise<T> {
  let res: Response
  try {
    res = await fetch(path, {
      ...init,
      headers: { Accept: 'application/json', ...(init?.body ? { 'Content-Type': 'application/json' } : {}), ...init?.headers },
    })
  } catch {
    throw new ApiError(0, 'network_error', 'Could not reach the server.')
  }
  const body: unknown = await res.json().catch(() => null)
  if (!res.ok) {
    const err = (body ?? {}) as { error?: string; message?: string }
    const retry = Number(res.headers.get('Retry-After'))
    throw new ApiError(
      res.status,
      err.error ?? 'http_error',
      err.message ?? `Request failed (${res.status}).`,
      Number.isFinite(retry) && retry > 0 ? retry : null,
    )
  }
  return body as T
}

/** Same-origin WebSocket URL: wss on https, ws on http (Caddy and the Vite proxy both serve /ws). */
export function wsUrl(params: Record<string, string | number | undefined>, loc: Location = window.location): string {
  const scheme = loc.protocol === 'https:' ? 'wss' : 'ws'
  const query = new URLSearchParams()
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined) query.set(key, String(value))
  }
  return `${scheme}://${loc.host}/ws?${query.toString()}`
}
