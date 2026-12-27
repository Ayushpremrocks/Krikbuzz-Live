import { Component, type ErrorInfo, type ReactNode } from 'react'

interface Props {
  /** What broke, for the message: "this tab", "the app". */
  area: string
  children: ReactNode
}

/**
 * Keeps one broken view from blanking the screen: shows an error state with a retry, and the
 * rest of the match centre (and the live feed) keeps running.
 */
export class ErrorBoundary extends Component<Props, { failed: boolean }> {
  state = { failed: false }

  static getDerivedStateFromError() {
    return { failed: true }
  }

  componentDidCatch(error: Error, info: ErrorInfo) {
    console.error(`Crash in ${this.props.area}:`, error, info.componentStack)
  }

  render() {
    if (!this.state.failed) return this.props.children
    return (
      <div role="alert" className="space-y-3 rounded-xl bg-wicket-500/15 p-4 text-sm">
        <p>Something went wrong in {this.props.area}. The live match is unaffected.</p>
        <button
          type="button"
          onClick={() => this.setState({ failed: false })}
          className="rounded-lg bg-saffron-400 px-3 py-2 font-semibold text-night-950"
        >
          Try again
        </button>
      </div>
    )
  }
}
