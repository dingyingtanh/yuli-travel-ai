import assert from 'node:assert/strict'
import test from 'node:test'
import { createSessionRequest, readEventStream } from '../src/api-session.js'

test('私有请求始终带发起会话的令牌，旧页面不能提交给新账号', async t => {
  const fetch = t.mock.method(globalThis, 'fetch', async () => Response.json([]))
  const first = createSessionRequest('first')
  const second = createSessionRequest('second')
  await first.request('/trips')
  first.close()
  await assert.rejects(first.request('/trips', { method: 'POST', body: { draft: 'old' } }), { name: 'AbortError' })
  await second.request('/trips')
  assert.deepEqual(fetch.mock.calls.map(({ arguments: [url, options] }) => [
    url, options.headers.get('X-CSRF-TOKEN'), options.cache
  ]), [['/api/trips', 'first', 'no-store'], ['/api/trips', 'second', 'no-store']])
})

test('退出时取消已经发出的请求', async t => {
  t.mock.method(globalThis, 'fetch', async (url, { signal }) => {
    return new Promise((resolve, reject) => signal.addEventListener('abort', () => reject(signal.reason), { once: true }))
  })
  const account = createSessionRequest('first')
  const pending = account.request('/ai/conversations')
  account.close()
  await assert.rejects(pending, { name: 'AbortError' })
})

test('流式回复保留空格、换行和跨分片的中文，完成事件结束读取', async () => {
  const bytes = new TextEncoder().encode('data:  日程\r\ndata:   活动\r\n\r\nevent:done\ndata:done\n\n')
  const response = new Response(new ReadableStream({
    start(controller) {
      for (const byte of bytes) controller.enqueue(Uint8Array.of(byte))
      controller.close()
    }
  }))
  const events = []
  await readEventStream(response, (event, data) => {
    events.push([event, data])
    if (event === 'done') return false
  })
  assert.deepEqual(events, [['message', ' 日程\n  活动'], ['done', 'done']])
})
