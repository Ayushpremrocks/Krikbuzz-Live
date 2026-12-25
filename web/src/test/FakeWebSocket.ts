/** Minimal controllable WebSocket for tests: tests drive server messages and closes. */
export class FakeWebSocket {
  static instances: FakeWebSocket[] = []
  static reset() {
    FakeWebSocket.instances = []
  }

  readonly url: string
  sent: string[] = []
  onmessage: ((event: MessageEvent<string>) => void) | null = null
  onclose: ((event: CloseEvent) => void) | null = null
  onopen: ((event: Event) => void) | null = null
  closed = false

  constructor(url: string) {
    this.url = url
    FakeWebSocket.instances.push(this)
  }

  send(data: string) {
    this.sent.push(data)
  }

  close() {
    this.closed = true
  }

  /** Simulate a message from the server. */
  serverSends(message: object) {
    this.onmessage?.({ data: JSON.stringify(message) } as MessageEvent<string>)
  }

  /** Simulate the server or network dropping the connection. */
  drop() {
    this.closed = true
    this.onclose?.({ code: 1006 } as CloseEvent)
  }
}

export const asWebSocket = FakeWebSocket as unknown as typeof WebSocket
