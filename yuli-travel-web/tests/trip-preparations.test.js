import assert from 'node:assert/strict'
import { setImmediate as settle } from 'node:timers/promises'
import test from 'node:test'
import { usePreparationItems } from '../src/trip-preparations.js'

test('准备记录从已绑定账号读取，含分隔符的 ID 仍作为单个路径段提交', async () => {
  const calls = []
  const records = usePreparationItems(async (path, options) => {
    calls.push([path, options])
    return options ? null : { items: { existing: true, invalid: 12 } }
  }, 'trip/a', 'checklist', value => typeof value === 'boolean')
  await settle()
  assert.deepEqual([...records.items], [['existing', true]])
  assert.equal(records.unreadable.value, true)
  await records.save('user/item', false)
  await records.remove('existing')
  assert.deepEqual([...records.items], [['user/item', false]])
  assert.deepEqual(calls, [
    ['/trips/trip%2Fa/preparations/checklist', undefined],
    ['/trips/trip%2Fa/preparations/checklist/user%2Fitem', { method: 'PUT', body: { value: false } }],
    ['/trips/trip%2Fa/preparations/checklist/existing', { method: 'DELETE', body: undefined }]
  ])
})

test('读取失败可重新加载，写入被拒绝和确认前都保留上一笔服务端值', async () => {
  let loaded = false
  let rejectWrite
  const records = usePreparationItems(async (_, options) => {
    if (options) return new Promise((_, reject) => { rejectWrite = reject })
    if (!loaded) throw new Error('读取失败')
    return { items: { a: 'tickets' } }
  }, 't1', 'budget-category', value => typeof value === 'string')
  await settle()
  assert.match(records.loadError.value, /读取失败/)
  await assert.rejects(records.save('a', 'food'))
  loaded = true
  await records.load()
  const save = records.save('a', 'food')
  assert.equal(records.pending.value, true)
  assert.equal(records.items.get('a'), 'tickets')
  await assert.rejects(records.remove('a'))
  rejectWrite(new Error('行程已删除'))
  await assert.rejects(save, /行程已删除/)
  assert.equal(records.pending.value, false)
  assert.equal(records.items.get('a'), 'tickets')
})
