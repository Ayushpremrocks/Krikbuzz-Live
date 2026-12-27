import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fakeToken } from '../../test/tokens'
import { setSession } from '../auth/session'
import { PredictPanel } from './PredictPanel'

const fan = { id: 7, email: 'asha@example.com', name: 'Asha', role: 'fan' as const }
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status })

interface Routes {
  open?: object
  mine?: object
  leaderboard?: object
  post?: (body: unknown) => Response
}

function serve(routes: Routes) {
  const calls: { url: string; init?: RequestInit }[] = []
  const fetchMock = vi.fn((url: string, init?: RequestInit) => {
    calls.push({ url, init })
    if (url.endsWith('/predictions/open')) {
      return Promise.resolve(json(routes.open ?? { edition: 3, innings: 1, over: 7, ballsUntilLock: 4, available: true, myPrediction: null }))
    }
    if (url.endsWith('/leaderboard')) return Promise.resolve(json(routes.leaderboard ?? { leaderboard: [] }))
    if (url.endsWith('/predictions') && init?.method === 'POST') {
      return Promise.resolve(routes.post ? routes.post(JSON.parse(String(init.body))) : json({}, 500))
    }
    if (url.endsWith('/predictions')) return Promise.resolve(json(routes.mine ?? { predictions: [] }))
    return Promise.resolve(json({ error: 'not_found', message: 'nope' }, 404))
  })
  vi.stubGlobal('fetch', fetchMock)
  return calls
}

function renderPanel() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <PredictPanel matchId="demo" />
    </QueryClientProvider>,
  )
}

const signIn = () => setSession({ token: fakeToken(Math.floor(Date.now() / 1000) + 3600, '7'), user: fan })

describe('PredictPanel', () => {
  beforeEach(() => setSession(null))
  afterEach(() => {
    setSession(null)
    vi.unstubAllGlobals()
  })

  it('shows the next over and asks a signed-out fan to sign in', async () => {
    serve({})
    const asked = vi.fn()
    window.addEventListener('krikbuzz:sign-in', asked)
    renderPanel()

    expect(await screen.findByRole('heading', { name: 'Innings 1 · Over 7' })).toBeInTheDocument()
    expect(screen.getByText('Locks in 4 balls')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }))
    expect(asked).toHaveBeenCalledOnce()
    window.removeEventListener('krikbuzz:sign-in', asked)
  })

  it('lets a signed-in fan pick a bucket with the keyboard and lock it in', async () => {
    signIn()
    let posted: unknown
    const calls = serve({
      post: (body) => {
        posted = body
        return json({ id: 1, edition: 3, innings: 1, over: 7, bucket: '6-10', status: 'pending', points: 0, actualRuns: null, createdAt: '' }, 201)
      },
    })
    const user = userEvent.setup()
    renderPanel()

    const submit = await screen.findByRole('button', { name: 'Lock it in' })
    expect(submit).toBeDisabled()
    const group = screen.getByRole('group', { name: 'Runs in over 7' })
    const radios = within(group).getAllByRole('radio')
    expect(radios.map((r) => (r as HTMLInputElement).value)).toEqual(['0-5', '6-10', '11+'])

    radios[0]!.focus()
    await user.keyboard('{ArrowRight}')
    expect(screen.getByRole('radio', { name: /6-10/ })).toBeChecked()
    await user.click(submit)

    expect(posted).toEqual({ innings: 1, over: 7, bucket: '6-10' })
    const post = calls.find((c) => c.init?.method === 'POST')!
    expect(new Headers(post.init!.headers).get('Authorization')).toMatch(/^Bearer /)
  })

  it('shows the server explanation when the over has already locked', async () => {
    signIn()
    serve({ post: () => json({ error: 'conflict', message: 'Over 7 of innings 1 has started: predictions are locked.' }, 409) })
    const user = userEvent.setup()
    renderPanel()

    await user.click(await screen.findByRole('radio', { name: /11\+/ }))
    await user.click(screen.getByRole('button', { name: 'Lock it in' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Over 7 of innings 1 has started: predictions are locked.')
  })

  it('shows an existing call instead of the form', async () => {
    signIn()
    serve({
      open: {
        edition: 3,
        innings: 2,
        over: 1,
        ballsUntilLock: 0,
        available: true,
        myPrediction: { id: 4, edition: 3, innings: 2, over: 1, bucket: '0-5', status: 'pending', points: 0, actualRuns: null, createdAt: '' },
      },
    })
    renderPanel()
    expect(await screen.findByText('Locks with the next ball')).toBeInTheDocument()
    expect(screen.getByText(/Your call:/)).toHaveTextContent('Your call: 0-5 runs.')
    expect(screen.queryByRole('button', { name: 'Lock it in' })).not.toBeInTheDocument()
  })

  it('explains that the next match opens after the last over instead of offering a call', async () => {
    signIn()
    serve({ open: { edition: 4, innings: 1, over: 1, ballsUntilLock: 3, available: false, myPrediction: null } })
    renderPanel()
    expect(await screen.findByText(/This is the last over of the match/)).toBeInTheDocument()
    expect(screen.getByText('Next match')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Lock it in' })).not.toBeInTheDocument()
  })

  it('lists past calls with their outcome', async () => {
    signIn()
    serve({
      mine: {
        predictions: [
          { id: 3, edition: 3, innings: 1, over: 6, bucket: '6-10', status: 'scored', points: 10, actualRuns: 8, createdAt: '' },
          { id: 2, edition: 3, innings: 1, over: 5, bucket: '11+', status: 'scored', points: 3, actualRuns: 9, createdAt: '' },
          { id: 1, edition: 2, innings: 1, over: 20, bucket: '0-5', status: 'void', points: 0, actualRuns: null, createdAt: '' },
        ],
      },
    })
    renderPanel()
    const list = await screen.findByRole('region', { name: 'Your predictions' })
    const items = within(list).getAllByRole('listitem').map((li) => li.textContent)
    expect(items).toEqual([
      'Over 6 · 6-108 runs · 10 points',
      'Over 5 · 11+9 runs · 3 points',
      'Over 20 · 0-5Void: the over was not bowled',
    ])
  })

  it('ranks the leaderboard and marks the signed-in fan', async () => {
    signIn()
    serve({
      leaderboard: {
        leaderboard: [
          { rank: 1, userId: 9, name: 'Zara', points: 20, predictions: 2 },
          { rank: 2, userId: 7, name: 'Asha', points: 13, predictions: 3 },
          { rank: 2, userId: 8, name: 'Bela', points: 13, predictions: 4 },
        ],
      },
    })
    renderPanel()
    const rows = await screen.findAllByText(/calls$/)
    expect(rows).toHaveLength(3)
    const me = screen.getByText('(you)').closest('li')!
    expect(me).toHaveAttribute('aria-current', 'true')
    expect(me).toHaveTextContent('2Asha(you)3 calls13')
  })

  it('has an empty leaderboard state', async () => {
    serve({})
    renderPanel()
    expect(await screen.findByRole('heading', { name: 'No scores yet' })).toBeInTheDocument()
  })
})
