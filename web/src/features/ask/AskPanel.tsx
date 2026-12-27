import { useEffect, useId, useRef, useState, type FormEvent } from 'react'
import { EmptyState } from '../../components/EmptyState'
import { ApiError } from '../../lib/api'
import { MAX_QUESTION, questionLength, useAsk, type AskAnswer } from './api'
import { useSpeech } from './useSpeech'

export const SUGGESTIONS = [
  "What's the score?",
  'Who is the top scorer?',
  'Required run rate?',
  'What happened in the last over?',
  'Who is bowling?',
  'kitne run chahiye?',
]

interface Turn {
  id: number
  question: string
  reply: AskAnswer
}

function errorText(err: unknown, wait: number): string {
  if (!(err instanceof ApiError)) return 'Could not get an answer. Try again.'
  if (err.status === 429) return wait > 0 ? `Too many questions: ask again in ${wait}s.` : 'You can ask again now.'
  if (err.status === 0) return 'You look offline. Ask again when you reconnect.'
  return err.message
}

function sourceLabel(source: string): string {
  return source === 'keywords' ? 'Matched by keywords' : `Stat picked by AI (${source})`
}

export function AskPanel({ matchId, offline }: { matchId: string; offline: boolean }) {
  const ask = useAsk(matchId)
  const [question, setQuestion] = useState('')
  const [turns, setTurns] = useState<Turn[]>([])
  const [wait, setWait] = useState(0)
  const latestRef = useRef<HTMLLIElement>(null)
  const nextId = useRef(1)
  const ids = useId()

  const length = questionLength(question)
  const tooLong = length > MAX_QUESTION

  useEffect(() => {
    if (wait <= 0) return
    const t = setTimeout(() => setWait((w) => w - 1), 1000)
    return () => clearTimeout(t)
  }, [wait])

  // A new answer takes focus so screen readers read it (answers are not a live region).
  const newest = turns.at(-1)?.id
  useEffect(() => {
    if (newest !== undefined) latestRef.current?.focus()
  }, [newest])

  const send = (text: string) => {
    if (questionLength(text) === 0 || questionLength(text) > MAX_QUESTION || wait > 0 || offline) return
    const asked = text.trim()
    ask.mutate(asked, {
      onSuccess: (reply) => {
        setTurns((t) => [...t, { id: nextId.current++, question: asked, reply }].slice(-10))
        setQuestion('')
      },
      onError: (err) => {
        if (err instanceof ApiError && err.status === 429) setWait(err.retryAfter ?? 30)
      },
    })
  }

  // Voice: the final transcript is asked straight away; typing always works too.
  const voice = useSpeech((text) => {
    setQuestion(text)
    send(text)
  })

  const submit = (e: FormEvent) => {
    e.preventDefault()
    send(question)
  }

  const blocked = offline || wait > 0 || ask.isPending

  return (
    <section aria-label="Ask the match" className="flex flex-col gap-3">
      {turns.length === 0 ? (
        <EmptyState title="Ask the match">
          Ask in English or Hinglish. Answers are worked out from the ball data, never guessed.
        </EmptyState>
      ) : (
        <ol aria-label="Questions and answers" className="space-y-3">
          {turns.map((t) => (
            <li
              key={t.id}
              ref={t.id === newest ? latestRef : undefined}
              tabIndex={-1}
              className="space-y-1.5 rounded-xl outline-none focus-visible:ring-2 focus-visible:ring-saffron-400"
            >
              <p className="ml-auto w-fit max-w-[85%] rounded-2xl bg-pitch-500/25 px-3 py-2 text-sm">
                <span className="sr-only">You asked: </span>
                {t.question}
              </p>
              <div
                className={`max-w-[90%] rounded-2xl px-3 py-2 text-sm ring-1 ${t.reply.tool === 'cannot_answer' ? 'bg-night-800/60 ring-night-700' : 'bg-night-800 ring-saffron-400/30'}`}
              >
                <span className="sr-only">Answer: </span>
                <p>{t.reply.answer}</p>
                <p className="mt-1 text-[11px] text-mist">{sourceLabel(t.reply.source)}</p>
              </div>
            </li>
          ))}
        </ol>
      )}

      {ask.isPending ? (
        <p aria-busy="true" className="flex items-center gap-2 text-sm text-mist">
          <span className="h-2 w-2 animate-pulse rounded-full bg-saffron-400 motion-reduce:animate-none" aria-hidden="true" />
          Checking the ball data…
        </p>
      ) : null}

      <div role="group" aria-label="Suggested questions" className="flex flex-wrap gap-2">
        {SUGGESTIONS.map((s) => (
          <button
            key={s}
            type="button"
            onClick={() => send(s)}
            disabled={blocked}
            className="rounded-full bg-night-950/60 px-3 py-1.5 text-xs ring-1 ring-night-700 hover:ring-saffron-400 disabled:opacity-50"
          >
            {s}
          </button>
        ))}
      </div>

      <form onSubmit={submit} className="space-y-1.5">
        {voice.listening ? (
          <p role="status" className="flex items-center gap-2 text-sm text-saffron-300">
            <span className="h-2 w-2 animate-pulse rounded-full bg-wicket-500 motion-reduce:animate-none" aria-hidden="true" />
            Listening… ask your question, then pause.
          </p>
        ) : null}
        <div className="flex gap-2">
          <label htmlFor={`${ids}-q`} className="sr-only">
            Question
          </label>
          <input
            id={`${ids}-q`}
            value={voice.listening && voice.interim ? voice.interim : question}
            onChange={(e) => setQuestion(e.target.value)}
            readOnly={voice.listening}
            placeholder={offline ? 'Offline: Ask works again when you reconnect' : 'Ask about the score, players, overs…'}
            aria-describedby={`${ids}-count ${ids}-err`}
            aria-invalid={tooLong || undefined}
            disabled={offline}
            autoComplete="off"
            enterKeyHint="send"
            className="min-w-0 flex-1 rounded-xl bg-night-950/60 px-3 py-2.5 text-sm ring-1 ring-night-700 placeholder:text-mist/70 disabled:opacity-60"
          />
          {voice.supported ? (
            <button
              type="button"
              aria-pressed={voice.listening}
              aria-label="Ask by voice"
              title="Ask by voice (your browser's speech service turns it into text)"
              disabled={blocked && !voice.listening}
              onClick={() => (voice.listening ? voice.stop() : voice.start())}
              className={`grid w-11 shrink-0 place-items-center rounded-xl ring-1 disabled:opacity-50 ${voice.listening ? 'bg-wicket-500 text-chalk ring-wicket-500' : 'bg-night-950/60 text-chalk ring-night-700 hover:ring-saffron-400'}`}
            >
              <svg aria-hidden="true" viewBox="0 0 24 24" className="h-5 w-5" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round">
                <rect x="9" y="3" width="6" height="11" rx="3" />
                <path d="M5 11a7 7 0 0 0 14 0M12 18v3" />
              </svg>
            </button>
          ) : null}
          <button type="submit" disabled={blocked || length === 0 || tooLong} className="rounded-xl bg-saffron-400 px-4 font-semibold text-night-950 disabled:opacity-50">
            Ask
          </button>
        </div>
        <div className="flex justify-between gap-2 text-xs">
          <p id={`${ids}-err`} role={ask.isError || voice.error ? 'alert' : undefined} className="text-red-300">
            {ask.isError ? errorText(ask.error, wait) : (voice.error ?? '')}
          </p>
          <p id={`${ids}-count`} className={tooLong ? 'text-red-300' : 'text-mist'}>
            {length}/{MAX_QUESTION}
          </p>
        </div>
      </form>
    </section>
  )
}
