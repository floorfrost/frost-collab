import type { IncomingMessage, ServerResponse } from 'node:http'
import { handleFrostRequest, loadApiConfig } from '../src/app.ts'
import { createSessionStore } from '../src/store.ts'

const store = createSessionStore()

function readBody(req: IncomingMessage): Promise<string> {
  return new Promise((resolve, reject) => {
    const chunks: Buffer[] = []
    let total = 0
    req.on('data', (chunk: Buffer) => {
      total += chunk.length
      if (total > 16 * 1024) {
        reject(new Error('Payload too large'))
        return
      }
      chunks.push(chunk)
    })
    req.on('end', () => resolve(Buffer.concat(chunks).toString('utf-8')))
    req.on('error', reject)
  })
}

export default async function handler(req: IncomingMessage, res: ServerResponse) {
  const config = loadApiConfig()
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
}
