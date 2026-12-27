import { useEffect, useId, useLayoutEffect, useRef, useState, type FormEvent } from 'react'
import { EmptyState } from '../../components/EmptyState'
import { ApiError } from '../../lib/api'
import { requestSignIn } from '../auth/signInRequest'
import { useSession } from '../auth/session'
import { chatLength, MAX_CHAT, useChatHistory, useSendChat } from './api'

const timeFormat = new Intl.DateTimeFormat(undefined, { hour: '2-digit', minute: '2-digit' })

function errorText(err: unknown, wait: number): string {
  if (!(err instanceof ApiError)) return 'Could not send. Try again.'
  if (err.status === 429) return wait > 0 ? `Slow down: you can send again in ${wait}s.` : 'You can send again now.'
  if (err.status === 0) return 'You look offline. Your message was not sent.'
  return err.message
}

export function ChatPanel({ matchId, offline }: { matchId: string; offline: boolean }) {
  const session = useSession()
  const history = useChatHistory(matchId)
  const send = useSendChat(matchId)
  const [text, setText] = useState('')
  const [wait, setWait] = useState(0)
  const [unseen, setUnseen] = useState(0)
  const listRef = useRef<HTMLOListElement>(null)
  const atBottom = useRef(true)
  const lastSeenId = useRef(0)
  const ids = useId()

  const messages = history.data?.messages ?? []
  const length = chatLength(text)
  const tooLong = length > MAX_CHAT

  // Stay pinned to the newest message unless the fan has scrolled up to read.
  // (Tracked by id: the list is capped, so its length stops changing.)
  const newestId = messages.at(-1)?.id ?? 0
  useLayoutEffect(() => {
    const list = listRef.current
    const added = messages.filter((m) => m.id > lastSeenId.current).length
    const first = lastSeenId.current === 0
    lastSeenId.current = newestId
    if (!list || added === 0) return
    if (first || atBottom.current) list.scrollTop = list.scrollHeight
    else setUnseen((n) => n + added)
    // eslint-disable-next-line react-hooks/exhaustive-deps -- runs when the newest message changes
  }, [newestId])

  // Count down a 429's Retry-After.
  useEffect(() => {
    if (wait <= 0) return
    const t = setTimeout(() => setWait((w) => w - 1), 1000)
    return () => clearTimeout(t)
  }, [wait])

  const onScroll = () => {
    const list = listRef.current
    if (!list) return
    atBottom.current = list.scrollHeight - list.scrollTop - list.clientHeight < 40
    if (atBottom.current) setUnseen(0)
  }

  const jumpToLatest = () => {
    const list = listRef.current
    if (list) list.scrollTop = list.scrollHeight
    atBottom.current = true
    setUnseen(0)
  }

  const submit = (e: FormEvent) => {
    e.preventDefault()
    if (length === 0 || tooLong || wait > 0) return
    send.mutate(text, {
      onSuccess: () => {
        setText('')
        jumpToLatest()
      },
      onError: (err) => {
        if (err instanceof ApiError && err.status === 429) setWait(err.retryAfter ?? 10)
      },
    })
  }

  return (
    <section aria-label="Fan chat" className="flex flex-col gap-3">
      {history.isPending ? (
        <div aria-busy="true" className="space-y-2">
          {[0, 1, 2].map((i) => (
            <div key={i} className="h-12 animate-pulse rounded-xl bg-night-800" />
          ))}
          <span className="sr-only">Loading chat</span>
        </div>
      ) : history.isError ? (
        <p role="alert" className="rounded-xl bg-wicket-500/15 p-3 text-sm">
          Chat is unavailable right now. It will reload when the connection is back.
        </p>
      ) : messages.length === 0 ? (
        <EmptyState title="Fan chat">No messages yet. Say something about the match.</EmptyState>
      ) : (
        <div className="relative">
          <ol
            ref={listRef}
            onScroll={onScroll}
            tabIndex={0}
            aria-label="Chat messages, newest last"
            className="max-h-[55dvh] space-y-2 overflow-y-auto overscroll-contain rounded-xl pr-1"
          >
            {messages.map((m) => {
              const mine = session?.user.id === m.user.id
              return (
                <li key={m.id} className={`flex ${mine ? 'justify-end' : ''}`}>
                  <div className={`max-w-[85%] rounded-2xl px-3 py-2 text-sm ${mine ? 'bg-pitch-500/25' : 'bg-night-800/80 ring-1 ring-night-700'}`}>
                    <p className="text-xs text-mist">
                      <span className="font-semibold text-saffron-300">{mine ? 'You' : m.user.name}</span>
                      <span aria-hidden="true"> · </span>
                      <time dateTime={m.createdAt}>{timeFormat.format(new Date(m.createdAt))}</time>
                    </p>
                    <p className="mt-0.5 break-words">{m.text}</p>
                  </div>
                </li>
              )
            })}
          </ol>
          {unseen > 0 ? (
            <button
              type="button"
              onClick={jumpToLatest}
              className="absolute bottom-2 left-1/2 -translate-x-1/2 rounded-full bg-saffron-400 px-3 py-1 text-xs font-semibold text-night-950 shadow-lg"
            >
              {unseen} new {unseen === 1 ? 'message' : 'messages'}
            </button>
          ) : null}
        </div>
      )}

      {!session ? (
        <div className="flex items-center justify-between gap-3 rounded-xl bg-night-950/60 p-3 text-sm">
          <span className="text-mist">Sign in to join the chat.</span>
          <button type="button" onClick={requestSignIn} className="rounded-lg bg-saffron-400 px-3 py-2 font-semibold text-night-950 hover:bg-saffron-300">
            Sign in
          </button>
        </div>
      ) : (
        <form onSubmit={submit} className="space-y-1.5">
          <div className="flex gap-2">
            <label htmlFor={`${ids}-text`} className="sr-only">
              Message
            </label>
            <input
              id={`${ids}-text`}
              value={text}
              onChange={(e) => setText(e.target.value)}
              placeholder={offline ? 'Offline: chat resumes when you reconnect' : 'Say something about the match'}
              aria-describedby={`${ids}-count ${ids}-err`}
              aria-invalid={tooLong || undefined}
              disabled={offline}
              autoComplete="off"
              enterKeyHint="send"
              className="min-w-0 flex-1 rounded-xl bg-night-950/60 px-3 py-2.5 text-sm ring-1 ring-night-700 placeholder:text-mist/70 disabled:opacity-60"
            />
            <button
              type="submit"
              disabled={offline || length === 0 || tooLong || wait > 0 || send.isPending}
              className="rounded-xl bg-pitch-500 px-4 font-semibold disabled:opacity-50"
            >
              Send
            </button>
          </div>
          <div className="flex justify-between gap-2 text-xs">
            <p id={`${ids}-err`} role={send.isError ? 'alert' : undefined} className="text-red-300">
              {send.isError ? errorText(send.error, wait) : ''}
            </p>
            <p id={`${ids}-count`} className={tooLong ? 'text-red-300' : 'text-mist'}>
              {length}/{MAX_CHAT}
            </p>
          </div>
        </form>
      )}
    </section>
  )
}
