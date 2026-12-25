import { act, renderHook } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { asWebSocket, FakeWebSocket } from '../../test/FakeWebSocket'
import { useRealtimeProbe } from './useRealtimeProbe'

describe('useRealtimeProbe', () => {
  beforeEach(() => {
    FakeWebSocket.reset()
    vi.useFakeTimers()
  })
  afterEach(() => vi.useRealTimers())

  it('connects to the demo match and becomes open on hello', () => {
    const { result } = renderHook(() => useRealtimeProbe('demo', asWebSocket))
    expect(result.current.status).toBe('connecting')
    const socket = FakeWebSocket.instances[0]!
    expect(socket.url).toMatch(/\/ws\?matchId=demo$/)

    act(() => socket.serverSends({ type: 'hello', instance: 'app2', ts: 1 }))
    expect(result.current.status).toBe('open')
    expect(result.current.instance).toBe('app2')
  })

  it('pings after hello and records round-trip time from pong', () => {
    const { result } = renderHook(() => useRealtimeProbe('demo', asWebSocket))
    const socket = FakeWebSocket.instances[0]!
    act(() => socket.serverSends({ type: 'hello', instance: 'app1', ts: 1 }))
    expect(socket.sent.map((s) => JSON.parse(s))).toEqual([{ type: 'ping' }])

    act(() => socket.serverSends({ type: 'pong', ts: 2 }))
    expect(result.current.rttMs).not.toBeNull()
  })

  it('shows reconnecting after a drop and opens a new socket after backoff', () => {
    const { result } = renderHook(() => useRealtimeProbe('demo', asWebSocket))
    act(() => FakeWebSocket.instances[0]!.drop())
    expect(result.current.status).toBe('reconnecting')

    act(() => vi.advanceTimersByTime(15_000))
    expect(FakeWebSocket.instances).toHaveLength(2)
  })

  it('closes its socket and stops reconnecting on unmount', () => {
    const { unmount } = renderHook(() => useRealtimeProbe('demo', asWebSocket))
    const socket = FakeWebSocket.instances[0]!
    unmount()
    expect(socket.closed).toBe(true)
    act(() => vi.advanceTimersByTime(30_000))
    expect(FakeWebSocket.instances).toHaveLength(1)
  })
})
