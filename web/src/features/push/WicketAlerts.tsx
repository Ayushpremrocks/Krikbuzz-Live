import { ApiError } from '../../lib/api'
import { useSession } from '../auth/session'
import { requestSignIn } from '../auth/signInRequest'
import { permission, pushSupported, usePushKey, usePushStatus, useTogglePush } from './push'

function errorText(error: unknown): string {
  if (error instanceof ApiError && error.status === 0) return 'You are offline. Try again when you are back online.'
  return error instanceof Error ? error.message : 'Could not change wicket alerts. Try again.'
}

const button =
  'shrink-0 rounded-lg px-3 py-1.5 text-sm font-semibold disabled:opacity-60'

/** Opt-in wicket notifications (Web Push). Hidden when the browser or the server can't do them. */
export function WicketAlerts({ offline }: { offline: boolean }) {
  const session = useSession()
  const key = usePushKey()
  const status = usePushStatus(session)
  const toggle = useTogglePush(session, key.data?.publicKey)

  if (!pushSupported() || !key.data?.enabled) return null

  const on = status.data === true
  const blocked = permission() === 'denied'

  let action
  if (!session) {
    action = (
      <button type="button" className={`${button} bg-night-900 text-chalk ring-1 ring-night-700 hover:bg-night-950`} onClick={requestSignIn}>
        Sign in to turn on
      </button>
    )
  } else if (!blocked) {
    action = (
      <button
        type="button"
        disabled={toggle.isPending || status.isPending || offline}
        className={`${button} ${on ? 'bg-night-900 text-chalk ring-1 ring-night-700 hover:bg-night-950' : 'bg-saffron-400 text-night-950 hover:bg-saffron-300'}`}
        onClick={() => toggle.mutate(!on)}
      >
        {toggle.isPending ? 'Please wait…' : on ? 'Turn off' : 'Turn on'}
      </button>
    )
  }

  return (
    <section aria-labelledby="wicket-alerts-title" className="rounded-xl bg-night-800/70 p-3 ring-1 ring-night-700">
      <div className="flex items-center justify-between gap-3">
        <div className="min-w-0">
          <h2 id="wicket-alerts-title" className="font-display text-base font-semibold uppercase tracking-wide">
            Wicket alerts {on ? <span className="ml-1 text-sm text-pitch-400">on</span> : null}
          </h2>
          <p className="text-xs text-mist">
            {!session
              ? 'Sign in to get a notification for every wicket, even with the app closed.'
              : blocked
                ? 'Notifications are blocked for this site. Allow them in your browser settings to get wicket alerts.'
                : on
                  ? 'You get a notification for every wicket on this device.'
                  : 'Get a notification for every wicket, even with the app closed.'}
          </p>
        </div>
        {action}
      </div>
      {toggle.isError ? (
        <p role="alert" className="mt-2 rounded-lg bg-wicket-500/15 px-3 py-2 text-sm text-red-200">
          {errorText(toggle.error)}
        </p>
      ) : null}
    </section>
  )
}
