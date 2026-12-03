import { handleFrostRequest, loadApiConfig } from '../src/app.js'
import { createSessionStore } from '../src/store.js'

const MAX_BODY_BYTES = 16 * 1024
const store = createSessionStore()

function resolveRoutedPath(requestUrl: string): string {
  const parsed = new URL(requestUrl, 'http://localhost')
  const rewritten = parsed.searchParams.get('__route')
  if (rewritten) {
    parsed.searchParams.delete('__route')
    const qs = parsed.searchParams.toString()
    return qs ? `${rewritten}?${qs}` : rewritten
  }
  return `${parsed.pathname}${parsed.search}`
}

async function handleWebRequest(request: Request): Promise<Response> {
  try {
    const rawBody = request.method === 'GET' || request.method === 'HEAD'
      ? ''
      : await request.text()
    if (Buffer.byteLength(rawBody, 'utf-8') > MAX_BODY_BYTES) {
      return Response.json({ ok: false, error: 'Payload too large' }, { status: 413 })
    }

    const headers: Record<string, string> = {}
    request.headers.forEach((value, key) => {
      headers[key.toLowerCase()] = value
    })

    const result = await handleFrostRequest(
      {
        method: request.method,
        url: resolveRoutedPath(request.url),
        headers,
        rawBody,
        remoteAddress: headers['x-forwarded-for'] ?? headers['x-real-ip'] ?? '',
      },
      store,
      loadApiConfig(),
    )

    return Response.json(result.body, { status: result.status })
  } catch (error) {
    return Response.json(
      { ok: false, error: (error as Error)?.message ?? 'Internal error' },
      { status: 500 },
    )
  }
}

export async function GET(request: Request): Promise<Response> {
  return handleWebRequest(request)
}

export async function POST(request: Request): Promise<Response> {
  return handleWebRequest(request)
}

export async function DELETE(request: Request): Promise<Response> {
  return handleWebRequest(request)
}
