import type { BallMsg } from '../features/match/types'

/** A legal dot ball; override what the test cares about. */
export function ball(seq: number, over = 1, ballInOver = 1, patch: Partial<BallMsg> = {}): BallMsg {
  return {
    type: 'ball',
    seq,
    matchId: 'demo',
    edition: 1,
    innings: 1,
    over,
    ballInOver,
    overs: `${over - 1}.${ballInOver}`,
    batter: 'Arjun Mehra',
    nonStriker: 'Kabir Sethi',
    bowler: 'Ravi Dhillon',
    runsBat: 0,
    extras: null,
    totalRuns: 0,
    isLegal: true,
    freeHit: false,
    wicket: null,
    score: { runs: 10, wickets: 1, legalBalls: (over - 1) * 6 + ballInOver, overs: `${over - 1}.${ballInOver}`, runRate: 6 },
    target: null,
    createdAt: '2026-12-27T10:00:00Z',
    ...patch,
  }
}
