import { hashIp, normalizeIp, timingSafeEqualText, verifySignedHeaders } from './crypto.js'
import type { FrostSessionRecord, SessionStore } from './store.js'

export type IpMatchMode = 'strict' | 'username_only'

export interface FrostVerifyApiConfig {
  clientSigningSecret: string
  serverApiKey: string
  openVerifyMode: boolean
  ipHashSalt: string
  sessionTtlMs: number
  ipMatchMode: IpMatchMode
}

export interface IncomingRequestInfo {
  method: string
  url: string
  headers: Record<string, string | string[] | undefined>
  rawBody: string
  remoteAddress?: string
}

export interface ApiResponse {
  status: number
  body: Record<string, unknown>
}

const VALID_MC_NAME = /^[A-Za-z0-9_]{1,32}$/

export function loadApiConfig(env: NodeJS.ProcessEnv = process.env): FrostVerifyApiConfig {
  const ttlRaw = Number(env.SESSION_TTL_MS ?? 180_000)
  const sessionTtlMs = Number.isFinite(ttlRaw) && ttlRaw >= 10_000 ? Math.floor(ttlRaw) : 180_000
  const ipMatchMode: IpMatchMode = env.IP_MATCH_MODE === 'username_only' ? 'username_only' : 'strict'
  const serverApiKey = (env.SERVER_API_KEY ?? '').trim()
  const openVerifyMode = env.OPEN_VERIFY_MODE === 'true' || env.OPEN_VERIFY_MODE === '1' || !serverApiKey
  return {
    clientSigningSecret: (env.CLIENT_SIGNING_SECRET ?? '').trim(),
    serverApiKey,
    openVerifyMode,
    ipHashSalt: (env.IP_HASH_SALT ?? 'frost-default-salt').trim(),
    sessionTtlMs,
    ipMatchMode,
  }
}

export function buildSessionKey(username: string, ipHash: string, mode: IpMatchMode): string {
  const normalizedName = username.trim().toLowerCase()
  return mode === 'username_only' ? normalizedName : `${normalizedName}:${ipHash}`
}

function extractCallerIp(req: IncomingRequestInfo): string {
  return (
    normalizeIp(req.headers['x-forwarded-for']) ||
    normalizeIp(req.headers['x-real-ip']) ||
    normalizeIp(req.remoteAddress)
  )
}

function parseJsonBody(rawBody: string): Record<string, unknown> | undefined {
  if (!rawBody.trim()) return {}
  try {
    const parsed = JSON.parse(rawBody)
    return parsed && typeof parsed === 'object' ? (parsed as Record<string, unknown>) : undefined
  } catch {
    return undefined
  }
}

function checkBearerKey(headers: Record<string, string | string[] | undefined>, expectedKey: string): boolean {
  if (!expectedKey) return false
  const rawAuth = headers.authorization ?? headers.Authorization
  const auth = (Array.isArray(rawAuth) ? rawAuth[0] : rawAuth)?.trim() ?? ''
  if (!auth.startsWith('Bearer ')) return false
  const token = auth.slice(7).trim()
  return !!token && timingSafeEqualText(token, expectedKey)
}

/**
 * Pure HTTP handler shared by Node HTTP server and Vercel serverless entrypoints.
 */
export async function handleFrostRequest(
  req: IncomingRequestInfo,
  store: SessionStore,
  config: FrostVerifyApiConfig,
  nowMs = Date.now(),
): Promise<ApiResponse> {
  const parsedUrl = new URL(req.url, 'http://localhost')
  const path = parsedUrl.pathname.replace(/\/+$/, '') || '/'
  const method = req.method.toUpperCase()

  if (path === '/' && method === 'GET') {
    return {
      status: 200,
      body: {
        ok: true,
        service: 'frost-verify-api',
        status: 'running',
        store: store.kind,
        ipMatchMode: config.ipMatchMode,
        endpoints: ['/health', '/api/heartbeat', '/api/verify'],
      },
    }
  }

  if ((path === '/health' || path === '/api/health') && method === 'GET') {
    return {
      status: 200,
      body: {
        ok: true,
        service: 'frost-verify-api',
        store: store.kind,
        ipMatchMode: config.ipMatchMode,
      },
    }
  }

  if (path === '/api/heartbeat' && (method === 'POST' || method === 'DELETE')) {
    const sigCheck = verifySignedHeaders(req.headers, req.rawBody, config.clientSigningSecret, nowMs)
    if (!sigCheck.ok) {
      return { status: 401, body: { ok: false, error: sigCheck.reason ?? 'Unauthorized' } }
    }
    if (sigCheck.nonce) {
      const freshNonce = await store.consumeNonce(sigCheck.nonce, 240_000, nowMs)
      if (!freshNonce) {
        return { status: 409, body: { ok: false, error: 'Replay nonce detected' } }
      }
    }

    const payload = parseJsonBody(req.rawBody)
    if (!payload) {
      return { status: 400, body: { ok: false, error: 'Invalid JSON body' } }
    }

    const username = typeof payload.username === 'string' ? payload.username.trim() : ''
    if (!VALID_MC_NAME.test(username)) {
      return { status: 400, body: { ok: false, error: 'Invalid Minecraft username' } }
    }

    const callerIp = extractCallerIp(req)
    if (config.ipMatchMode === 'strict' && !callerIp) {
      return { status: 400, body: { ok: false, error: 'Unable to determine caller IP' } }
    }
    const ipHash = callerIp ? hashIp(callerIp, config.ipHashSalt) : ''
    const sessionKey = buildSessionKey(username, ipHash, config.ipMatchMode)

    if (method === 'DELETE') {
      await store.remove(sessionKey)
      return { status: 200, body: { ok: true, removed: true } }
    }

    const record: FrostSessionRecord = {
      username,
      uuid: typeof payload.uuid === 'string' ? payload.uuid.trim() : '',
      ipHash,
      launcherVersion: typeof payload.launcherVersion === 'string' ? payload.launcherVersion.trim() : 'unknown',
      launchId: typeof payload.launchId === 'string' ? payload.launchId.trim() : '',
      minecraftVersion: typeof payload.minecraftVersion === 'string' ? payload.minecraftVersion.trim() : undefined,
      updatedAt: nowMs,
      expiresAt: nowMs + config.sessionTtlMs,
    }

    await store.upsert(sessionKey, record, config.sessionTtlMs)
    return {
      status: 200,
      body: {
        ok: true,
        expiresAt: record.expiresAt,
      },
    }
  }

  if (path === '/api/verify' && (method === 'GET' || method === 'POST')) {
    if (!config.openVerifyMode && !checkBearerKey(req.headers, config.serverApiKey)) {
      return { status: 401, body: { ok: false, error: 'Invalid server API key' } }
    }

    let username = parsedUrl.searchParams.get('username')?.trim() ?? ''
    let rawIp = parsedUrl.searchParams.get('ip')?.trim() ?? ''
    let providedIpHash = parsedUrl.searchParams.get('ipHash')?.trim().toLowerCase() ?? ''

    if (method === 'POST') {
      const body = parseJsonBody(req.rawBody)
      if (!body) {
        return { status: 400, body: { ok: false, error: 'Invalid JSON body' } }
      }
      if (typeof body.username === 'string') username = body.username.trim()
      if (typeof body.ip === 'string') rawIp = body.ip.trim()
      if (typeof body.ipHash === 'string') providedIpHash = body.ipHash.trim().toLowerCase()
    }

    if (!VALID_MC_NAME.test(username)) {
      return { status: 400, body: { ok: false, error: 'Invalid username' } }
    }

    let ipHash = providedIpHash
    if (!ipHash && rawIp) {
      const normalized = normalizeIp(rawIp)
      if (normalized) {
        ipHash = hashIp(normalized, config.ipHashSalt)
      }
    }

    if (config.ipMatchMode === 'strict' && !/^[a-f0-9]{64}$/.test(ipHash)) {
      return { status: 400, body: { ok: false, error: 'Missing valid ip or ipHash for strict verification' } }
    }

    const sessionKey = buildSessionKey(username, ipHash, config.ipMatchMode)
    const match = await store.find(sessionKey, nowMs)
    if (!match) {
      return { status: 200, body: { ok: true, verified: false } }
    }

    return {
      status: 200,
      body: {
        ok: true,
        verified: true,
        username: match.username,
        launcherVersion: match.launcherVersion,
        expiresAt: match.expiresAt,
      },
    }
  }

  return { status: 404, body: { ok: false, error: 'Not found' } }
}
