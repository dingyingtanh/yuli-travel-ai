import { inject } from 'vue'

export const sessionRequestKey = Symbol('sessionRequest')

export function useSessionRequest() {
  return inject(sessionRequestKey)()
}

/** 请求始终使用发起页面的会话令牌，退出或换号时取消请求。 */
export function createSessionRequest(csrfToken, onSessionError = () => {}) {
  const session = new AbortController()
  async function request(path, { method = 'GET', body, signal, timeout = 90_000, readStream } = {}) {
    const deadline = AbortSignal.timeout(timeout)
    const combined = AbortSignal.any([session.signal, deadline, ...(signal ? [signal] : [])])
    try {
      combined.throwIfAborted()
      const headers = new Headers({ Accept: readStream ? 'text/event-stream' : 'application/json' })
      if (csrfToken) headers.set('X-CSRF-TOKEN', csrfToken)
      if (body !== undefined) headers.set('Content-Type', 'application/json')
      const response = await fetch('/api' + path, {
        method, headers, credentials: 'same-origin', cache: 'no-store', signal: combined,
        body: body === undefined ? undefined : JSON.stringify(body)
      })
      combined.throwIfAborted()
      if (!response.ok) {
        const data = await response.json().catch(() => null)
        combined.throwIfAborted()
        if (!path.startsWith('/auth/') && (response.status === 401 || response.status === 403)) onSessionError()
        const endpointMissing = path === '/auth/session' && response.status === 404
        const error = new Error(endpointMissing ? '当前后端尚未加载账号功能，请重新运行后端服务。'
          : data?.message || '请求未能完成，请重试。')
        error.status = response.status
        throw error
      }
      if (readStream && response.headers.get('content-type')?.startsWith('text/event-stream')) {
        return await readStream(response)
      }
      if (response.status === 204) return null
      const data = await response.json()
      combined.throwIfAborted()
      return data
    } catch (error) {
      if (deadline.aborted && !session.signal.aborted && !signal?.aborted) {
        throw new Error('等待服务响应超时，请重试。')
      }
      if (error instanceof TypeError && !combined.aborted) {
        throw new Error('无法连接服务，请重试。')
      }
      throw error
    }
  }
  request.isCurrent = () => !session.signal.aborted
  return { request, close: () => session.abort() }
}

/** 按 SSE 行读取，保留正文换行和分隔空格后的原始内容。 */
export async function readEventStream(response, onEvent) {
  if (!response.body) throw new Error('未收到流式回复。')
  const reader = response.body.pipeThrough(new TextDecoderStream()).getReader()
  let buffer = ''
  let event = 'message'
  let data = []
  try {
    for (;;) {
      const { done, value } = await reader.read()
      if (done) return
      buffer += value
      for (;;) {
        const end = buffer.search(/[\r\n]/)
        if (end < 0 || (buffer[end] === '\r' && end === buffer.length - 1)) break
        const line = buffer.slice(0, end)
        buffer = buffer.slice(end + (buffer.slice(end, end + 2) === '\r\n' ? 2 : 1))
        if (!line) {
          if (data.length && onEvent(event, data.join('\n')) === false) return
          event = 'message'
          data = []
          continue
        }
        const colon = line.indexOf(':')
        const field = colon < 0 ? line : line.slice(0, colon)
        const value = colon < 0 ? '' : line.slice(colon + 1).replace(/^ /, '')
        if (field === 'event') event = value || 'message'
        if (field === 'data') data.push(value)
      }
    }
  } finally {
    await reader.cancel().catch(() => {})
    reader.releaseLock()
  }
}
