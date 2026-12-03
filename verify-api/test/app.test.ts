import assert from 'node:assert/strict'
import test from 'node:test'
import { hashIp, signFrostPayload } from '../src/crypto.js'
import { createFrostVerifyServer } from '../src/server.js'

const TEST_ENV: NodeJS.ProcessEnv = {
  CLIENT_SIGNING_SECRET: 'client-signing-secret-123',
  SERVER_API_KEY: 'server-secret-key-456',
  IP_HASH_SALT: 'salt-789',
  SESSION_TTL_MS: '60000',
  IP_MATCH_MODE: 'strict',
}

async function startTestServer(env = TEST_ENV) {
  const server = createFrostVerifyServer(env)
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve))
  const address = server.address() as { port: number }
  return {
    baseUrl: `http://127.0.0.1:${address.port}`,
    close: () => new Promise<void>((resolve, reject) => server.close(err => (err ? reject(err) : resolve()))),
  }
}

function makeSignedHeaders(body: string, secret: string, nonce: string, timestamp = String(Date.now())) {
  return {
    'content-type': 'application/json',
    'x-frost-timestamp': timestamp,
    'x-frost-nonce': nonce,
    'x-frost-signature': signFrostPayload(body, secret, timestamp, nonce),
  }
}

test('verifies signed Frost heartbeat, blocks spoofing from another IP, and removes on exit', async () => {
  const srv = await startTestServer()
  try {
    const body = JSON.stringify({
      username: 'AaravFrost',
      uuid: 'offline-uuid',
      launcherVersion: '0.76.0',
      launchId: 'launch-1',
    })

    const hbRes = await fetch(`${srv.baseUrl}/api/heartbeat`, {
      method: 'POST',
      headers: {
        ...makeSignedHeaders(body, TEST_ENV.CLIENT_SIGNING_SECRET!, 'nonce-unique-1'),
        'x-forwarded-for': '203.0.113.10',
      },
      body,
    })
    assert.equal(hbRes.status, 200)

    // Replay with identical nonce must fail
    const replayRes = await fetch(`${srv.baseUrl}/api/heartbeat`, {
      method: 'POST',
      headers: {
        ...makeSignedHeaders(body, TEST_ENV.CLIENT_SIGNING_SECRET!, 'nonce-unique-1'),
        'x-forwarded-for': '203.0.113.10',
      },
      body,
    })
    assert.equal(replayRes.status, 409)

    // Matching username + IP hash verifies cleanly (case-insensitive username)
    const verifyGood = await fetch(`${srv.baseUrl}/api/verify`, {
      method: 'POST',
      headers: {
        authorization: `Bearer ${TEST_ENV.SERVER_API_KEY}`,
        'content-type': 'application/json',
      },
      body: JSON.stringify({
        username: 'aaravfrost',
        ipHash: hashIp('203.0.113.10', TEST_ENV.IP_HASH_SALT!),
      }),
    })
    assert.equal(verifyGood.status, 200)
    const verifyGoodJson = (await verifyGood.json()) as any
    assert.equal(verifyGoodJson.verified, true)
    assert.equal(verifyGoodJson.launcherVersion, '0.76.0')

    // Offline spoof attempt: same username from a DIFFERENT IP must be rejected
    const verifySpoof = await fetch(`${srv.baseUrl}/api/verify`, {
      method: 'POST',
      headers: {
        authorization: `Bearer ${TEST_ENV.SERVER_API_KEY}`,
        'content-type': 'application/json',
      },
      body: JSON.stringify({
        username: 'AaravFrost',
        ip: '198.51.100.99',
      }),
    })
    assert.equal(verifySpoof.status, 200)
    const verifySpoofJson = (await verifySpoof.json()) as any
    assert.equal(verifySpoofJson.verified, false)

    // Wrong server key must return 401
    const unauth = await fetch(`${srv.baseUrl}/api/verify?username=AaravFrost&ip=203.0.113.10`, {
      headers: { authorization: 'Bearer wrong-key' },
    })
    assert.equal(unauth.status, 401)

    // Game exit DELETE removes active Frost session immediately
    const delRes = await fetch(`${srv.baseUrl}/api/heartbeat`, {
      method: 'DELETE',
      headers: {
        ...makeSignedHeaders(body, TEST_ENV.CLIENT_SIGNING_SECRET!, 'nonce-unique-2'),
        'x-forwarded-for': '203.0.113.10',
      },
      body,
    })
    assert.equal(delRes.status, 200)

    const verifyAfterExit = await fetch(`${srv.baseUrl}/api/verify`, {
      method: 'POST',
      headers: {
        authorization: `Bearer ${TEST_ENV.SERVER_API_KEY}`,
        'content-type': 'application/json',
      },
      body: JSON.stringify({
        username: 'AaravFrost',
        ip: '203.0.113.10',
      }),
    })
    const verifyAfterJson = (await verifyAfterExit.json()) as any
    assert.equal(verifyAfterJson.verified, false)
  } finally {
    await srv.close()
  }
})

test('rejects tampered signature and expired timestamp', async () => {
  const srv = await startTestServer()
  try {
    const body = JSON.stringify({ username: 'TestUser' })
    const badSig = await fetch(`${srv.baseUrl}/api/heartbeat`, {
      method: 'POST',
      headers: {
        'content-type': 'application/json',
        'x-frost-timestamp': String(Date.now()),
        'x-frost-nonce': 'nonce-bad-1',
        'x-frost-signature': '0000deadbeef',
      },
      body,
    })
    assert.equal(badSig.status, 401)

    const staleTs = String(Date.now() - 10 * 60 * 1000)
    const expired = await fetch(`${srv.baseUrl}/api/heartbeat`, {
      method: 'POST',
      headers: makeSignedHeaders(body, TEST_ENV.CLIENT_SIGNING_SECRET!, 'nonce-stale-1', staleTs),
      body,
    })
    assert.equal(expired.status, 401)
  } finally {
    await srv.close()
  }
})

test('supports Zero-Key collab mode when OPEN_VERIFY_MODE=true and no keys are set', async () => {
  const srv = await startTestServer({
    CLIENT_SIGNING_SECRET: '',
    SERVER_API_KEY: '',
    OPEN_VERIFY_MODE: 'true',
    IP_MATCH_MODE: 'username_only',
  })
  try {
    const hbRes = await fetch(`${srv.baseUrl}/api/heartbeat`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ username: 'ZeroKeyPlayer', launcherVersion: '0.76.0' }),
    })
    assert.equal(hbRes.status, 200)

    const verifyRes = await fetch(`${srv.baseUrl}/api/verify`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ username: 'zerokeyplayer' }),
    }).then(r => r.json()) as any
    assert.equal(verifyRes.verified, true)
    assert.equal(verifyRes.launcherVersion, '0.76.0')
  } finally {
    await srv.close()
  }
})
