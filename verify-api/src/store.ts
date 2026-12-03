export interface FrostSessionRecord {
  username: string
  uuid: string
  ipHash: string
  launcherVersion: string
  launchId: string
  minecraftVersion?: string
  updatedAt: number
  expiresAt: number
}

export interface SessionStore {
  readonly kind: 'memory' | 'upstash'
  upsert(key: string, record: FrostSessionRecord, ttlMs: number): Promise<void>
  find(key: string, nowMs?: number): Promise<FrostSessionRecord | undefined>
  remove(key: string): Promise<void>
  consumeNonce(nonce: string, ttlMs: number, nowMs?: number): Promise<boolean>
}

/**
 * Single-instance TTL-backed session and nonce store.
 */
export class MemorySessionStore implements SessionStore {
  readonly kind = 'memory' as const
  private sessions = new Map<string, FrostSessionRecord>()
  private nonces = new Map<string, number>()

  private sweepExpired(nowMs: number) {
    for (const [key, value] of this.sessions) {
      if (value.expiresAt <= nowMs) {
        this.sessions.delete(key)
      }
    }
    for (const [nonce, expiresAt] of this.nonces) {
      if (expiresAt <= nowMs) {
        this.nonces.delete(nonce)
      }
    }
  }

  async upsert(key: string, record: FrostSessionRecord, ttlMs: number): Promise<void> {
    const now = record.updatedAt
    if (this.sessions.size > 5000) {
      this.sweepExpired(now)
    }
    this.sessions.set(key, {
      ...record,
      expiresAt: now + ttlMs,
    })
  }

  async find(key: string, nowMs = Date.now()): Promise<FrostSessionRecord | undefined> {
    const entry = this.sessions.get(key)
    if (!entry) return undefined
    if (entry.expiresAt <= nowMs) {
      this.sessions.delete(key)
      return undefined
    }
    return entry
  }

  async remove(key: string): Promise<void> {
    this.sessions.delete(key)
  }

  async consumeNonce(nonce: string, ttlMs: number, nowMs = Date.now()): Promise<boolean> {
    if (this.nonces.size > 5000) {
      this.sweepExpired(nowMs)
    }
    const existing = this.nonces.get(nonce)
    if (existing !== undefined && existing > nowMs) {
      return false
    }
    this.nonces.set(nonce, nowMs + ttlMs)
    return true
  }
}

/**
 * Upstash Redis REST session store for multi-instance serverless deployments (e.g. Vercel).
 */
export class UpstashSessionStore implements SessionStore {
  readonly kind = 'upstash' as const
  private readonly baseUrl: string
  private readonly token: string

  constructor(baseUrl: string, token: string) {
    this.baseUrl = baseUrl.replace(/\/+$/, '')
    this.token = token
  }

  private async runCommand<T = unknown>(command: Array<string | number>): Promise<T> {
    const res = await fetch(this.baseUrl, {
      method: 'POST',
      headers: {
        authorization: `Bearer ${this.token}`,
        'content-type': 'application/json',
      },
      body: JSON.stringify(command),
    })
    if (!res.ok) {
      throw new Error(`Upstash REST command failed: HTTP ${res.status}`)
    }
    const data = (await res.json()) as { result: T; error?: string }
    if (data.error) {
      throw new Error(`Upstash REST error: ${data.error}`)
    }
    return data.result
  }

  async upsert(key: string, record: FrostSessionRecord, ttlMs: number): Promise<void> {
    const ttl = Math.max(1000, ttlMs)
    await this.runCommand(['SET', `frost:sess:${key}`, JSON.stringify(record), 'PX', ttl])
  }

  async find(key: string, nowMs = Date.now()): Promise<FrostSessionRecord | undefined> {
    const raw = await this.runCommand<string | null>(['GET', `frost:sess:${key}`])
    if (!raw) return undefined
    try {
      const parsed = JSON.parse(raw) as FrostSessionRecord
      return parsed.expiresAt > nowMs ? parsed : undefined
    } catch {
      return undefined
    }
  }

  async remove(key: string): Promise<void> {
    await this.runCommand(['DEL', `frost:sess:${key}`])
  }

  async consumeNonce(nonce: string, ttlMs: number): Promise<boolean> {
    const ttl = Math.max(1000, ttlMs)
    const result = await this.runCommand<string | null>([
      'SET',
      `frost:nonce:${nonce}`,
      '1',
      'PX',
      ttl,
      'NX',
    ])
    return result === 'OK'
  }
}

export function createSessionStore(env: NodeJS.ProcessEnv = process.env): SessionStore {
  const url = env.UPSTASH_REDIS_REST_URL?.trim()
  const token = env.UPSTASH_REDIS_REST_TOKEN?.trim()
  if (url && token) {
    return new UpstashSessionStore(url, token)
  }
  return new MemorySessionStore()
}
