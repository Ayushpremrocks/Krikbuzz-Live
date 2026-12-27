import { useSyncExternalStore } from 'react'

export type Role = 'fan' | 'admin'

export interface User {
  id: number
  email: string
  name: string
  role: Role
}

/** What signup and login return: {"token": "...", "user": {...}} (docs/CONTRACT.md). */
export interface Session {
  token: string
  user: User
}

const STORAGE_KEY = 'krikbuzz.session'
/** Treat a token as expired slightly early so a request never leaves with a dying token. */
const EXPIRY_MARGIN_MS = 30_000

/** Reads `exp` from the JWT payload (not verified: the server does that). Null if unreadable. */
export function tokenExpiresAt(token: string): number | null {
  const payload = token.split('.')[1]
  if (!payload) return null
  try {
    const json = atob(payload.replace(/-/g, '+').replace(/_/g, '/').padEnd(Math.ceil(payload.length / 4) * 4, '='))
    const exp = (JSON.parse(json) as { exp?: unknown }).exp
    return typeof exp === 'number' ? exp * 1000 : null
  } catch {
    return null
  }
}

function isSession(value: unknown): value is Session {
  const s = value as Session | null
  return (
    typeof s?.token === 'string' &&
    typeof s.user?.id === 'number' &&
    typeof s.user.email === 'string' &&
    typeof s.user.name === 'string' &&
    (s.user.role === 'fan' || s.user.role === 'admin')
  )
}

function isLive(session: Session, now: number): boolean {
  const exp = tokenExpiresAt(session.token)
  return exp !== null && exp - EXPIRY_MARGIN_MS > now
}

/** The stored session, or null if missing, malformed or expired. */
export function loadSession(storage: Storage = localStorage, now: number = Date.now()): Session | null {
  try {
    const parsed: unknown = JSON.parse(storage.getItem(STORAGE_KEY) ?? 'null')
    return isSession(parsed) && isLive(parsed, now) ? parsed : null
  } catch {
    return null
  }
}

type Listener = () => void
const listeners = new Set<Listener>()
let current: Session | null = typeof localStorage === 'undefined' ? null : loadSession()
let expiryTimer: ReturnType<typeof setTimeout> | undefined

function scheduleExpiry() {
  clearTimeout(expiryTimer)
  const exp = current ? tokenExpiresAt(current.token) : null
  if (exp !== null) {
    // Timers above ~24.8 days overflow; tokens live 12 h, so this is always in range.
    expiryTimer = setTimeout(() => setSession(null), Math.max(0, exp - EXPIRY_MARGIN_MS - Date.now()))
  }
}

export function setSession(session: Session | null) {
  current = session
  try {
    if (session) localStorage.setItem(STORAGE_KEY, JSON.stringify(session))
    else localStorage.removeItem(STORAGE_KEY)
  } catch {
    // Private mode or full storage: keep the session in memory only.
  }
  scheduleExpiry()
  listeners.forEach((l) => l())
}

export function getSession(): Session | null {
  return current
}

function subscribe(listener: Listener) {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

/** The signed-in session, kept in sync across components (and cleared when the token expires). */
export function useSession(): Session | null {
  return useSyncExternalStore(subscribe, getSession, () => null)
}

/** Authorization header for API calls that need a signed-in user. */
export function authHeader(session: Session | null): Record<string, string> {
  return session ? { Authorization: `Bearer ${session.token}` } : {}
}

scheduleExpiry()
