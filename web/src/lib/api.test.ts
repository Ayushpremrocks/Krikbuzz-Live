import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError, apiFetch, wsUrl } from './api'

const loc = (protocol: string, host: string) => ({ protocol, host }) as Location

describe('wsUrl', () => {
  it('uses wss on https pages and ws on http pages', () => {
    expect(wsUrl({ matchId: 'demo' }, loc('https:', 'x.sslip.io'))).toBe('wss://x.sslip.io/ws?matchId=demo')
    expect(wsUrl({ matchId: 'demo' }, loc('http:', 'localhost:5173'))).toBe('ws://localhost:5173/ws?matchId=demo')
  })

  it('adds since only when it is defined', () => {
    expect(wsUrl({ matchId: 'demo', since: 42 }, loc('https:', 'h'))).toBe('wss://h/ws?matchId=demo&since=42')
    expect(wsUrl({ matchId: 'demo', since: undefined }, loc('https:', 'h'))).toBe('wss://h/ws?matchId=demo')
  })
})

describe('apiFetch', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('returns the parsed body on success', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('{"status":"ok"}', { status: 200 })))
    await expect(apiFetch('/api/health')).resolves.toEqual({ status: 'ok' })
  })

  it('turns the contract error body into an ApiError with status and code', async () => {
    const body = JSON.stringify({ error: 'conflict', message: 'Already predicted this over.' })
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(body, { status: 409 })))
    await expect(apiFetch('/api/x')).rejects.toMatchObject({ status: 409, code: 'conflict', message: 'Already predicted this over.' })
  })

  it('keeps the Retry-After seconds of a 429', async () => {
    const body = JSON.stringify({ error: 'rate_limited', message: 'Slow down' })
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(body, { status: 429, headers: { 'Retry-After': '7' } })))
    await expect(apiFetch('/api/x')).rejects.toMatchObject({ status: 429, retryAfter: 7 })
  })

  it('reports a network failure as status 0', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')))
    const err = await apiFetch('/api/x').catch((e: unknown) => e)
    expect(err).toBeInstanceOf(ApiError)
    expect(err).toMatchObject({ status: 0, code: 'network_error' })
  })
})
