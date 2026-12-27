import { afterEach, describe, expect, it } from 'vitest'
import { authHeader, getSession, loadSession, setSession, tokenExpiresAt, type Session } from './session'

export function fakeToken(expSeconds: number): string {
  const b64url = (o: object) => btoa(JSON.stringify(o)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
  return `${b64url({ alg: 'HS256' })}.${b64url({ sub: '1', exp: expSeconds })}.signature`
}

const NOW = Date.UTC(2026, 11, 27, 10, 0, 0)
const user = { id: 1, email: 'fan@example.com', name: 'Fan', role: 'fan' as const }

function storageWith(value: unknown): Storage {
  const map = new Map<string, string>([['krikbuzz.session', JSON.stringify(value)]])
  return { getItem: (k: string) => map.get(k) ?? null } as Storage
}

describe('session', () => {
  afterEach(() => setSession(null))

  it('reads the expiry from the token payload', () => {
    expect(tokenExpiresAt(fakeToken(1_800_000_000))).toBe(1_800_000_000_000)
    expect(tokenExpiresAt('garbage')).toBeNull()
  })

  it('restores a stored session whose token is still valid', () => {
    const session: Session = { token: fakeToken(NOW / 1000 + 3600), user }
    expect(loadSession(storageWith(session), NOW)).toEqual(session)
  })

  it('drops a stored session whose token has expired or is about to', () => {
    expect(loadSession(storageWith({ token: fakeToken(NOW / 1000 - 1), user }), NOW)).toBeNull()
    expect(loadSession(storageWith({ token: fakeToken(NOW / 1000 + 10), user }), NOW)).toBeNull()
  })

  it('ignores malformed storage instead of crashing', () => {
    expect(loadSession(storageWith({ token: 5 }), NOW)).toBeNull()
    expect(loadSession({ getItem: () => '{not json' } as unknown as Storage, NOW)).toBeNull()
  })

  it('persists, exposes and clears the session', () => {
    const session: Session = { token: fakeToken(Date.now() / 1000 + 3600), user }
    setSession(session)
    expect(getSession()).toEqual(session)
    expect(JSON.parse(localStorage.getItem('krikbuzz.session') ?? 'null')).toEqual(session)

    setSession(null)
    expect(getSession()).toBeNull()
    expect(localStorage.getItem('krikbuzz.session')).toBeNull()
  })

  it('builds a Bearer header only when signed in', () => {
    expect(authHeader(null)).toEqual({})
    expect(authHeader({ token: 'abc', user })).toEqual({ Authorization: 'Bearer abc' })
  })
})
