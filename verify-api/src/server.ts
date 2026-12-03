import { createServer, type IncomingMessage, type ServerResponse } from 'node:http'
import { handleFrostRequest, loadApiConfig } from './app.ts'
import { createSessionStore } from './store.ts'

const MAX_BODY_BYTES = 16 * 1024

function readBody(req: IncomingMessage): Promise<string> {
  return new Promise((resolve, reject) => {
    const chunks: Buffer[] = []
    let total = 0
    req.on('data', (chunk: Buffer) => {
      total += chunk.length
      if (total > MAX_BODY_BYTES) {
        reject(new Error('Payload too large'))
        req.destroy()
        return
      }
      chunks.push(chunk)
    })
    req.on('end', () => resolve(Buffer.concat(chunks).toString('utf-8')))
    req.on('error', reject)
  })
}

export function createFrostVerifyServer(env: NodeJS.ProcessEnv = process.env) {
  const config = loadApiConfig(env)
  const store = createSessionStore(env)

  return createServer(async (req: IncomingMessage, res: ServerResponse) => {
    try {
      const rawBody = req.method === 'GET' || req.method === 'HEAD' ? '' : await readBody(req)
      const result = await handleFrostRequest(
        {
          method: req.method ?? 'GET',
          url: req.url ?? '/',
          headers: req.headers,
          rawBody,
          remoteAddress: req.socket.remoteAddress,
        },
        store,
        config,
      )
      res.writeHead(result.status, { 'content-type': 'application/json; charset=utf-8' })
      res.end(JSON.stringify(result.body))
    } catch (error) {
      const status = (error as Error)?.message === 'Payload too large' ? 413 : 500
      res.writeHead(status, { 'content-type': 'application/json; charset=utf-8' })
      res.end(JSON.stringify({ ok: false, error: (error as Error)?.message ?? 'Internal error' }))
    }
  })
}

const isMain = process.argv[1] && import.meta.url.endsWith(process.argv[1].replace(/\\/g, '/').split('/').pop()!)
if (isMain) {
  const port = Number(process.env.PORT ?? 3080)
  const server = createFrostVerifyServer()
  server.listen(port, () => {
    console.log(`[frost-verify-api] listening on http://0.0.0.0:${port}`)
  })
}
