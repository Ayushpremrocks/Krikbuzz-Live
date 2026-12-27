import type { BallMsg } from './types'

/**
 * The client's view of the current edition's deliveries. Pure functions so the merge rules
 * (dedupe by seq, keep seq order, drop older editions) are unit-tested without sockets.
 */
export interface FeedState {
  edition: number | null
  /** Highest seq seen, across editions. Reconnects resume from here with `since`. */
  lastSeq: number
  /** Current edition only, ascending by seq, capped. */
  balls: BallMsg[]
  commentary: Record<number, string>
  /** Who wrote each line: "template", or the model provider. */
  sources: Record<number, string>
}

export const FEED_CAP = 150

export const emptyFeed: FeedState = { edition: null, lastSeq: 0, balls: [], commentary: {}, sources: {} }

/** Merge one ball. Duplicates and balls from an older edition are ignored. */
export function addBall(state: FeedState, ball: BallMsg): FeedState {
  if (state.edition !== null && ball.edition < state.edition) {
    return { ...state, lastSeq: Math.max(state.lastSeq, ball.seq) }
  }
  const newEdition = state.edition === null || ball.edition > state.edition
  const balls = newEdition ? [] : state.balls
  if (!newEdition && balls.some((b) => b.seq === ball.seq)) return state

  let next = [...balls]
  const at = next.findIndex((b) => b.seq > ball.seq)
  if (at === -1) next.push(ball)
  else next.splice(at, 0, ball)
  if (next.length > FEED_CAP) next = next.slice(next.length - FEED_CAP)

  const commentary = newEdition ? {} : { ...state.commentary }
  const sources = newEdition ? {} : { ...state.sources }
  if (ball.commentary) commentary[ball.seq] = ball.commentary
  if (ball.commentary && ball.commentarySource) sources[ball.seq] = ball.commentarySource
  return { edition: ball.edition, lastSeq: Math.max(state.lastSeq, ball.seq), balls: next, commentary, sources }
}

export function addCommentary(state: FeedState, ballSeq: number, text: string, source?: string): FeedState {
  if (state.commentary[ballSeq] === text && (source === undefined || state.sources[ballSeq] === source)) return state
  const sources = source === undefined ? state.sources : { ...state.sources, [ballSeq]: source }
  return { ...state, commentary: { ...state.commentary, [ballSeq]: text }, sources }
}

/** True when a model (not a template) wrote this ball's line. */
export function isModelLine(state: FeedState, seq: number): boolean {
  const source = state.sources[seq]
  return source !== undefined && source !== 'template'
}

/** True when a live ball skips past the next expected seq, so the client must resync. */
export function isGap(state: FeedState, ball: BallMsg): boolean {
  return state.lastSeq > 0 && ball.seq > state.lastSeq + 1
}

/** Cricket notation for a delivery: "4.3". A wide or no-ball shows the number of the ball being re-bowled. */
export function deliveryLabel(b: BallMsg): string {
  return `${b.over - 1}.${b.isLegal ? b.ballInOver : b.ballInOver + 1}`
}

/** Short chip text: "W", "4", "1wd", "nb", "2lb", "•". */
export function chipText(b: BallMsg): string {
  if (b.wicket) return 'W'
  const x = b.extras
  if (x?.type === 'wide') return x.runs > 1 ? `${x.runs}wd` : 'wd'
  if (x?.type === 'noball') return b.runsBat > 0 ? `${b.runsBat}nb` : 'nb'
  if (x?.type === 'bye') return `${x.runs}b`
  if (x?.type === 'legbye') return `${x.runs}lb`
  return b.runsBat === 0 ? '•' : String(b.runsBat)
}

/** Deliveries in the over of the latest ball, for the "this over" strip. */
export function currentOver(state: FeedState): BallMsg[] {
  const last = state.balls.at(-1)
  if (!last) return []
  return state.balls.filter((b) => b.innings === last.innings && b.over === last.over)
}

/** Over summary for the live region, when `ball` completes an over. */
export function overSummary(state: FeedState, ball: BallMsg): string | null {
  if (!ball.isLegal || ball.ballInOver !== 6) return null
  const runs = state.balls
    .filter((b) => b.innings === ball.innings && b.over === ball.over)
    .reduce((sum, b) => sum + b.totalRuns, 0)
  return `End of over ${ball.over}: ${runs} ${runs === 1 ? 'run' : 'runs'}. Score ${ball.score.runs} for ${ball.score.wickets}.`
}

export function wicketAnnouncement(ball: BallMsg): string | null {
  if (!ball.wicket) return null
  const how = WICKET_WORDS[ball.wicket.kind] ?? ball.wicket.kind
  const by = ball.wicket.fielder ? ` by ${ball.wicket.fielder}` : ''
  return `Wicket! ${ball.wicket.playerOut} ${how}${by}. Score ${ball.score.runs} for ${ball.score.wickets}.`
}

export const WICKET_WORDS: Record<string, string> = {
  bowled: 'bowled',
  caught: 'caught',
  lbw: 'lbw',
  stumped: 'stumped',
  runout: 'run out',
}
