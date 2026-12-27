import { act, renderHook } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ball } from '../../test/balls'
import { asWebSocket, FakeWebSocket } from '../../test/FakeWebSocket'
import { useMatchFeed } from './useMatchFeed'

const socket = (i: number) => FakeWebSocket.instances[i]!
const seqs = (r: { current: { feed: { balls: { seq: number }[] } } }) => r.current.feed.balls.map((b) => b.seq)

function restBalls(...balls: object[]) {
  return new Response(JSON.stringify({ balls }), { status: 200 })
}

describe('useMatchFeed', () => {
  let fetchMock: ReturnType<typeof vi.fn>

  beforeEach(() => {
    FakeWebSocket.reset()
    vi.useFakeTimers()
    fetchMock = vi.fn().mockResolvedValue(restBalls())
    vi.stubGlobal('fetch', fetchMock)
  })
  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
  })

  it('goes live on its first connect and back-fills recent balls over REST', async () => {
    fetchMock.mockResolvedValue(restBalls(ball(98, 17, 2, { commentary: 'Driven.' }), ball(99, 17, 3)))
    const { result } = renderHook(() => useMatchFeed('demo', {}, asWebSocket))
    expect(socket(0).url).toMatch(/\/ws\?matchId=demo$/)

    act(() => socket(0).serverSends({ type: 'hello', matchId: 'demo', edition: 1, latestSeq: 100, instance: 'app2', ts: 1 }))
    expect(result.current.status).toBe('replaying')
    expect(fetchMock).toHaveBeenCalledWith('/api/matches/demo/balls?since=64', expect.anything())

    act(() => socket(0).serverSends({ type: 'caught_up', lastSeq: 100, ts: 2 }))
    act(() => socket(0).serverSends(ball(100, 17, 4)))
    await act(async () => {})
    expect(result.current.status).toBe('live')
    expect(result.current.instance).toBe('app2')
    expect(seqs(result)).toEqual([98, 99, 100])
    expect(result.current.feed.commentary[98]).toBe('Driven.')
  })

  it('reconnects with since = the last seq and drops replayed duplicates', () => {
    const { result } = renderHook(() => useMatchFeed('demo', {}, asWebSocket))
    act(() => {
      socket(0).serverSends({ type: 'hello', latestSeq: 0, ts: 1 })
      socket(0).serverSends({ type: 'caught_up', lastSeq: 0, ts: 1 })
      socket(0).serverSends(ball(1))
      socket(0).serverSends(ball(2, 1, 2))
    })
    act(() => socket(0).drop())
    expect(result.current.status).toBe('reconnecting')

    act(() => vi.advanceTimersByTime(500))
    expect(socket(1).url).toMatch(/since=2$/)
    act(() => {
      socket(1).serverSends({ type: 'hello', latestSeq: 4, ts: 3 })
      socket(1).serverSends(ball(2, 1, 2))
      socket(1).serverSends(ball(3, 1, 3))
      socket(1).serverSends({ type: 'caught_up', lastSeq: 3, ts: 3 })
      socket(1).serverSends(ball(3, 1, 3))
      socket(1).serverSends(ball(4, 1, 4))
    })
    expect(result.current.status).toBe('live')
    expect(seqs(result)).toEqual([1, 2, 3, 4])
    expect(fetchMock).not.toHaveBeenCalled()
  })

  it('fills a live seq gap from REST', async () => {
    fetchMock.mockResolvedValue(restBalls(ball(6, 1, 6), ball(7, 2, 1)))
    const { result } = renderHook(() => useMatchFeed('demo', {}, asWebSocket))
    act(() => {
      socket(0).serverSends({ type: 'hello', latestSeq: 0, ts: 1 })
      socket(0).serverSends({ type: 'caught_up', lastSeq: 0, ts: 1 })
      socket(0).serverSends(ball(5, 1, 5))
      socket(0).serverSends(ball(8, 2, 2))
    })
    expect(fetchMock).toHaveBeenCalledWith('/api/matches/demo/balls?since=5', expect.anything())
    await act(async () => {})
    expect(seqs(result)).toEqual([5, 6, 7, 8])
  })

  it('announces wickets and over ends only for live balls, not replay', () => {
    const { result } = renderHook(() => useMatchFeed('demo', {}, asWebSocket))
    const wicket = (seq: number) => ball(seq, 2, 3, { wicket: { kind: 'bowled', playerOut: 'Arjun Mehra', fielder: null } })
    act(() => {
      socket(0).serverSends({ type: 'hello', latestSeq: 0, ts: 1 })
      socket(0).serverSends(wicket(1))
    })
    expect(result.current.announcement).toBe('')
    act(() => {
      socket(0).serverSends({ type: 'caught_up', lastSeq: 1, ts: 1 })
      socket(0).serverSends(wicket(2))
    })
    expect(result.current.announcement).toBe('Wicket! Arjun Mehra bowled. Score 10 for 1.')
  })

  it('flags live wickets and boundaries as moments, never replayed ones', () => {
    const { result } = renderHook(() => useMatchFeed('demo', {}, asWebSocket))
    act(() => {
      socket(0).serverSends({ type: 'hello', latestSeq: 0, ts: 1 })
      socket(0).serverSends(ball(1, 1, 1, { runsBat: 6, totalRuns: 6 }))
    })
    expect(result.current.moment).toBeNull()
    act(() => {
      socket(0).serverSends({ type: 'caught_up', lastSeq: 1, ts: 1 })
      socket(0).serverSends(ball(2, 1, 2, { runsBat: 4, totalRuns: 4 }))
    })
    expect(result.current.moment).toEqual({ kind: 'four', seq: 2 })
    act(() => socket(0).serverSends(ball(3, 1, 3, { extras: { type: 'bye', runs: 4 }, totalRuns: 4 })))
    expect(result.current.moment).toEqual({ kind: 'four', seq: 2 })
    act(() => socket(0).serverSends(ball(4, 1, 4, { wicket: { kind: 'caught', playerOut: 'Arjun Mehra', fielder: 'X' } })))
    expect(result.current.moment).toEqual({ kind: 'wicket', seq: 4 })
  })

  it('hands innings summaries to the summary handler', () => {
    const onSummary = vi.fn()
    renderHook(() => useMatchFeed('demo', { onSummary }, asWebSocket))
    const msg = { type: 'innings_summary', edition: 2, innings: 1, ballSeq: 120, summary: 'S', highlights: ['a', 'b', 'c'], source: 'template', ts: 1 }
    act(() => socket(0).serverSends(msg))
    expect(onSummary).toHaveBeenCalledWith(msg)
  })

  it('keeps who wrote each commentary line', () => {
    const { result } = renderHook(() => useMatchFeed('demo', {}, asWebSocket))
    act(() => {
      socket(0).serverSends(ball(1))
      socket(0).serverSends({ type: 'commentary', ballSeq: 1, text: 'Beaten!', source: 'gemini', ts: 2 })
    })
    expect(result.current.feed.sources[1]).toBe('gemini')
  })

  it('attaches commentary to its ball and reports match events', () => {
    const onEvent = vi.fn()
    const { result } = renderHook(() => useMatchFeed('demo', { onEvent }, asWebSocket))
    act(() => {
      socket(0).serverSends({ type: 'hello', latestSeq: 0, ts: 1 })
      socket(0).serverSends(ball(1))
      socket(0).serverSends({ type: 'commentary', ballSeq: 1, text: 'Solid defence.', source: 'template', ts: 2 })
      socket(0).serverSends({ type: 'match_event', kind: 'innings_end', edition: 1, ballSeq: 1, ts: 2 })
    })
    expect(result.current.feed.commentary[1]).toBe('Solid defence.')
    expect(onEvent).toHaveBeenCalledWith(expect.objectContaining({ kind: 'innings_end' }))
  })

  it('hands prediction windows, scores and leaderboards to the prediction handler', () => {
    const onPrediction = vi.fn()
    renderHook(() => useMatchFeed('demo', { onPrediction }, asWebSocket))
    act(() => {
      socket(0).serverSends({ type: 'prediction_window', edition: 1, innings: 1, over: 3, status: 'locked', ballSeq: 13, ts: 1 })
      socket(0).serverSends({ type: 'prediction_scored', edition: 1, innings: 1, over: 2, runs: 7, bucket: '6-10', ballSeq: 12, ts: 1 })
      socket(0).serverSends({ type: 'leaderboard', top: [], ts: 1 })
    })
    expect(onPrediction.mock.calls.map(([m]) => m.type)).toEqual(['prediction_window', 'prediction_scored', 'leaderboard'])
  })

  it('hands chat messages to the chat handler and nothing else', () => {
    const onChat = vi.fn()
    const onPrediction = vi.fn()
    renderHook(() => useMatchFeed('demo', { onChat, onPrediction }, asWebSocket))
    const chat = { type: 'chat', id: 5, user: { id: 2, name: 'Ravi' }, text: 'shot!', createdAt: '2026-12-27T10:00:00Z', ts: 1 }
    act(() => socket(0).serverSends(chat))
    expect(onChat).toHaveBeenCalledWith(chat)
    expect(onPrediction).not.toHaveBeenCalled()
  })

  it('stops retrying when the server rejects the match, using its error message', () => {
    const { result } = renderHook(() => useMatchFeed('nope', {}, asWebSocket))
    act(() => socket(0).serverSends({ type: 'error', code: 4404, error: 'not_found', message: 'Unknown match.', ts: 1 }))
    expect(socket(0).closed).toBe(true)
    act(() => socket(0).drop())
    expect(result.current.status).toBe('failed')
    expect(result.current.failure).toBe('Unknown match.')
    act(() => vi.advanceTimersByTime(60_000))
    expect(FakeWebSocket.instances).toHaveLength(1)
  })

  it('reconnects after a server restart notice (1012)', () => {
    renderHook(() => useMatchFeed('demo', {}, asWebSocket))
    act(() => socket(0).serverSends({ type: 'error', code: 1012, error: 'restarting', message: 'Server restarting.', ts: 1 }))
    act(() => socket(0).drop())
    act(() => vi.advanceTimersByTime(15_000))
    expect(FakeWebSocket.instances).toHaveLength(2)
  })

  it('waits while offline and reconnects as soon as the browser is back online', () => {
    const { result } = renderHook(() => useMatchFeed('demo', {}, asWebSocket))
    const online = vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    act(() => window.dispatchEvent(new Event('offline')))
    act(() => socket(0).drop())
    act(() => vi.advanceTimersByTime(15_000))
    expect(result.current.status).toBe('offline')
    expect(FakeWebSocket.instances).toHaveLength(1)

    online.mockReturnValue(true)
    act(() => window.dispatchEvent(new Event('online')))
    expect(FakeWebSocket.instances).toHaveLength(2)
  })

  it('closes its socket and stops reconnecting on unmount', () => {
    const { unmount } = renderHook(() => useMatchFeed('demo', {}, asWebSocket))
    unmount()
    expect(socket(0).closed).toBe(true)
    act(() => vi.advanceTimersByTime(30_000))
    expect(FakeWebSocket.instances).toHaveLength(1)
  })
})
