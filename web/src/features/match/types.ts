/** Wire shapes from docs/CONTRACT.md. Only `ball` carries `seq`; everything else uses `ballSeq`. */
export interface BallMsg {
  type: 'ball'
  seq: number
  matchId: string
  edition: number
  innings: 1 | 2
  over: number
  ballInOver: number
  overs: string
  batter: string
  nonStriker: string
  bowler: string
  runsBat: number
  extras: { type: 'wide' | 'noball' | 'bye' | 'legbye'; runs: number } | null
  totalRuns: number
  isLegal: boolean
  freeHit: boolean
  wicket: { kind: string; playerOut: string; fielder: string | null } | null
  score: { runs: number; wickets: number; legalBalls: number; overs: string; runRate: number }
  target: number | null
  createdAt: string | number
  ts?: number
  /** Present on REST balls only. */
  commentary?: string | null
}

export interface MatchEventMsg {
  type: 'match_event'
  kind: 'edition_start' | 'innings_end' | 'result'
  edition: number
  ballSeq: number
  innings?: number
  team?: string
  runs?: number
  wickets?: number
  overs?: string
  target?: number
  result?: string
  teams?: { home: string; away: string }
  battingFirst?: string
}

export interface MatchSummary {
  id: string
  title: string
  status: string
  edition: number
  lastSeq: number
  teams: { home: string; away: string } | null
  score: {
    innings: number
    battingTeam: string
    runs: number
    wickets: number
    overs: string
    runRate: number
    target: number | null
  } | null
  result?: string | null
  innings?: { innings: number; team: string; runs: number; wickets: number; overs: string }[]
}
