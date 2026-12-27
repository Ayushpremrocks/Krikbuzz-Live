// Prints a fresh VAPID key pair for Web Push (base64url, the forms browsers and the server use).
// Put both lines in deploy/.env or the host's environment; never commit them.
import { generateKeyPairSync } from 'node:crypto'

const { publicKey, privateKey } = generateKeyPairSync('ec', { namedCurve: 'prime256v1' })
const pub = publicKey.export({ format: 'jwk' })
const priv = privateKey.export({ format: 'jwk' })
const raw = Buffer.concat([Buffer.from([4]), Buffer.from(pub.x, 'base64url'), Buffer.from(pub.y, 'base64url')])
console.log(`VAPID_PUBLIC_KEY=${raw.toString('base64url')}`)
console.log(`VAPID_PRIVATE_KEY=${priv.d}`)
