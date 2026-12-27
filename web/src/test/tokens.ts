/** An unsigned JWT-shaped token with the given expiry (the client only reads `exp`). */
export function fakeToken(expSeconds: number, sub = '1'): string {
  const b64url = (o: object) => btoa(JSON.stringify(o)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
  return `${b64url({ alg: 'HS256' })}.${b64url({ sub, exp: expSeconds })}.signature`
}
