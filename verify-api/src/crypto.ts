import { createHash, createHmac, timingSafeEqual } from 'node:crypto'

/**
 * Normalize an incoming IPv4/IPv6 address or x-forwarded-for header into a canonical IP string.
 */
export function normalizeIp(raw: string | string[] | undefined): string {
  const first = Array.isArray(raw) ? raw[0] : raw
  if (!first) return ''
  const hop = first.split(',')[0]?.trim() ?? ''
  if (!hop) return ''

  let ip = hop
  if (ip.startsWith('[') && ip.includes(']')) {
    ip = ip.slice(1, ip.indexOf(']'))
  } else if (/^\d{1,3}(\.\d{1,3}){3}:\d+$/.test(ip)) {
    ip = ip.slice(0, ip.lastIndexOf(':'))
  }

  if (ip.startsWith('::ffff:')) {
    ip = ip.slice(7)
  }
  if (ip === '::1') {
    ip = '127.0.0.1'
  }
  return ip.toLowerCase()
}

/**
 * Compute salted SHA-256 hash of a normalized client IP.
 */
export function hashIp(normalizedIp: string, salt: string): string {
  return createHash('sha256')
    .update(`${normalizedIp}:${salt}`)
    .digest('hex')
}

/**
 * Compute HMAC-SHA256 hex signature matching Frost Launcher's pluginFrostPresence.
 */
export function signFrostPayload(
  rawBody: string,
  secret: string,
  timestamp: string,
  nonce: string,
): string {
  return createHmac('sha256', secret)
    .update(`${timestamp}.${nonce}.${rawBody}`)
    .digest('hex')
}

/**
 * Constant-time string equality check via SHA-256 digests to avoid length side-channels.
 */
export function timingSafeEqualText(a: string, b: string): boolean {
  const digestA = createHash('sha256').update(a).digest()
  const digestB = createHash('sha256').update(b).digest()
  return timingSafeEqual(digestA, digestB)
}

export interface SignedHeaderCheckResult {
  ok: boolean
  reason?: string
  nonce?: string
}

/**
 * Validate timestamp freshness and HMAC-SHA256 signature on launcher heartbeat requests.
 */
export function verifySignedHeaders(
  headers: Record<string, string | string[] | undefined>,
  rawBody: string,
  clientSecret: string,
  nowMs = Date.now(),
  maxSkewMs = 120_000,
): SignedHeaderCheckResult {
  if (!clientSecret) {
    return { ok: true, nonce: undefined }
  }

  const getHeader = (name: string) => {
    const val = headers[name] ?? headers[name.toLowerCase()]
    return Array.isArray(val) ? val[0] : val
  }

  const timestampStr = getHeader('x-frost-timestamp')?.trim()
  const nonce = getHeader('x-frost-nonce')?.trim()
  const signature = getHeader('x-frost-signature')?.trim()

  if (!timestampStr || !nonce || !signature) {
    return { ok: false, reason: 'Missing required signature headers' }
  }
  if (nonce.length < 4 || nonce.length > 128) {
    return { ok: false, reason: 'Invalid nonce' }
  }

  const timestampMs = Number(timestampStr)
  if (!Number.isFinite(timestampMs) || Math.abs(nowMs - timestampMs) > maxSkewMs) {
    return { ok: false, reason: 'Expired or invalid timestamp' }
  }

  const expected = signFrostPayload(rawBody, clientSecret, timestampStr, nonce)
  if (!timingSafeEqualText(signature, expected)) {
    return { ok: false, reason: 'Invalid signature' }
  }

  return { ok: true, nonce }
}
