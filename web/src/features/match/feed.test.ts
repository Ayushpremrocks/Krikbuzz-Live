import { describe, expect, it } from 'vitest'
import { ball } from '../../test/balls'
import { addBall, addCommentary, chipText, currentOver, deliveryLabel, emptyFeed, FEED_CAP, isGap, overSummary, wicketAnnouncement } from './feed'

const seqs = (s: { balls: { seq: number }[] }) => s.balls.map((b) => b.seq)

describe('feed reducer', () => {
  it('ignores a ball it already has, so replay and live overlap never duplicates', () => {
    let s = addBall(emptyFeed, ball(1))
    s = addBall(s, ball(2, 1, 2))
    const again = addBall(s, ball(2, 1, 2))
    expect(again).toBe(s)
    expect(seqs(again)).toEqual([1, 2])
  })

  it('keeps balls in seq order when a back-fill arrives after live balls', () => {
    let s = addBall(emptyFeed, ball(10, 2, 4))
    for (const b of [ball(8, 2, 2), ball(9, 2, 3), ball(7, 2, 1)]) s = addBall(s, b)
    expect(seqs(s)).toEqual([7, 8, 9, 10])
    expect(s.lastSeq).toBe(10)
  })

  it('starts a fresh feed on a new edition and ignores late balls from the old one', () => {
    let s = addBall(emptyFeed, ball(250, 20, 6))
    s = addCommentary(s, 250, 'Last ball')
    s = addBall(s, ball(251, 1, 1, { edition: 2 }))
    expect(seqs(s)).toEqual([251])
    expect(s.commentary).toEqual({})
    s = addBall(s, ball(249, 20, 5))
    expect(seqs(s)).toEqual([251])
  })

  it('caps the feed at the newest balls', () => {
    let s = emptyFeed
    for (let i = 1; i <= FEED_CAP + 20; i++) s = addBall(s, ball(i))
    expect(s.balls).toHaveLength(FEED_CAP)
    expect(s.balls[0]!.seq).toBe(21)
  })

  it('keeps REST commentary and accepts commentary that arrives later', () => {
    let s = addBall(emptyFeed, ball(1, 1, 1, { commentary: 'Tight start.' }))
    s = addBall(s, ball(2, 1, 2))
    s = addCommentary(s, 2, 'Beaten outside off.')
    expect(s.commentary).toEqual({ 1: 'Tight start.', 2: 'Beaten outside off.' })
  })

  it('detects a gap only when a ball skips past the next seq', () => {
    const s = addBall(emptyFeed, ball(5))
    expect(isGap(s, ball(6))).toBe(false)
    expect(isGap(s, ball(8))).toBe(true)
    expect(isGap(emptyFeed, ball(40))).toBe(false)
  })
})

describe('delivery labels', () => {
  it('numbers legal balls in cricket notation and re-bowled extras as the next ball', () => {
    expect(deliveryLabel(ball(1, 5, 3))).toBe('4.3')
    expect(deliveryLabel(ball(2, 5, 3, { isLegal: false, extras: { type: 'wide', runs: 1 } }))).toBe('4.4')
    expect(deliveryLabel(ball(3, 1, 6))).toBe('0.6')
  })

  it('shows chips for runs, extras and wickets', () => {
    expect(chipText(ball(1))).toBe('•')
    expect(chipText(ball(1, 1, 1, { runsBat: 4, totalRuns: 4 }))).toBe('4')
    expect(chipText(ball(1, 1, 1, { isLegal: false, extras: { type: 'wide', runs: 1 } }))).toBe('wd')
    expect(chipText(ball(1, 1, 1, { isLegal: false, extras: { type: 'wide', runs: 5 } }))).toBe('5wd')
    expect(chipText(ball(1, 1, 1, { isLegal: false, runsBat: 6, extras: { type: 'noball', runs: 1 } }))).toBe('6nb')
    expect(chipText(ball(1, 1, 1, { extras: { type: 'legbye', runs: 2 } }))).toBe('2lb')
    expect(chipText(ball(1, 1, 1, { wicket: { kind: 'bowled', playerOut: 'Arjun Mehra', fielder: null } }))).toBe('W')
  })

  it('lists the deliveries of the latest over, extras included', () => {
    let s = emptyFeed
    for (const b of [ball(1, 1, 6), ball(2, 2, 0, { isLegal: false, extras: { type: 'wide', runs: 1 } }), ball(3, 2, 1)]) s = addBall(s, b)
    expect(currentOver(s).map((b) => b.seq)).toEqual([2, 3])
  })
})

describe('announcements', () => {
  it('summarises an over on its sixth legal ball with all runs, extras included', () => {
    let s = emptyFeed
    const over = [
      ball(1, 3, 1, { runsBat: 4, totalRuns: 4 }),
      ball(2, 3, 1, { isLegal: false, extras: { type: 'wide', runs: 1 }, totalRuns: 1 }),
      ball(3, 3, 2),
      ball(4, 3, 3, { runsBat: 1, totalRuns: 1 }),
      ball(5, 3, 4),
      ball(6, 3, 5, { extras: { type: 'bye', runs: 2 }, totalRuns: 2 }),
    ]
    for (const b of over) s = addBall(s, b)
    expect(overSummary(s, over[4]!)).toBeNull()
    const last = ball(7, 3, 6, { runsBat: 6, totalRuns: 6, score: { runs: 30, wickets: 2, legalBalls: 18, overs: '3.0', runRate: 10 } })
    s = addBall(s, last)
    expect(overSummary(s, last)).toBe('End of over 3: 14 runs. Score 30 for 2.')
  })

  it('announces a wicket with how it fell', () => {
    const w = ball(9, 4, 2, { wicket: { kind: 'runout', playerOut: 'Kabir Sethi', fielder: 'Dev Rawal' } })
    expect(wicketAnnouncement(w)).toBe('Wicket! Kabir Sethi run out by Dev Rawal. Score 10 for 1.')
    expect(wicketAnnouncement(ball(10))).toBeNull()
  })
})
