/** Lets any screen ask the header's account panel to open (e.g. "Sign in to predict"). */
const EVENT = 'krikbuzz:sign-in'

export function requestSignIn() {
  window.dispatchEvent(new Event(EVENT))
}

export function onSignInRequest(listener: () => void): () => void {
  window.addEventListener(EVENT, listener)
  return () => window.removeEventListener(EVENT, listener)
}
