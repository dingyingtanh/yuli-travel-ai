import assert from 'node:assert/strict'
import test from 'node:test'
import { completeSavedDraft, createChatDraft, createChatSourceDraft, needsItineraryCompletion, readChatSource } from '../src/chat-itinerary.js'
import { validateTripRecord, summarizeCosts } from '../src/trip-planner.js'

const japanTrip = { destination: '日本', days: 5, travelers: 2, budget: null, preferences: '' }
const question = '第一次去日本自由行怎么安排？'
const places = ['东京站', '浅草寺', '上野公园', '新宿御苑', '羽田机场']
function japanPlan() {
  return {
    trip: { ...japanTrip },
    days: places.map((place, index) => ({
      dayNumber: index + 1,
      title: place,
      activities: [{ title: '游览' + place, time: '10:30', location: place,
        estimatedCost: index * 30, notes: '建议时段，人民币估算以现场为准。' }]
    }))
  }
}

function stubImport(t, result) {
  return t.mock.fn(async () => structuredClone(result))
}

test('完整问答交给整理服务，五天行程的活动、时间、地点和金额均可回读', async t => {
  const result = japanPlan()
  const endpoint = stubImport(t, result)
  const source = question + '\n关东（东京）5天方案。\n第一天：抵达后熟悉酒店周边。\n' + places.join(' → ')
  const draft = await createChatDraft(endpoint, source, question)
  const [url, options] = endpoint.mock.calls[0].arguments
  assert.equal(url, '/ai/itineraries/from-chat')
  assert.equal(options.method, 'POST')
  assert.deepEqual(options.body, { source, question })
  assert.equal(needsItineraryCompletion(draft), false)
  assert.equal(readChatSource(draft), '')
  assert.deepEqual(draft.trip, japanTrip)
  for (const [index, day] of draft.days.entries()) {
    assert.equal(day.dayNumber, index + 1)
    const activity = day.activities[0]
    assert.ok(activity.id)
    assert.notEqual(activity.title, question)
    assert.equal(activity.time, '10:30')
    assert.equal(activity.location, places[index])
    assert.equal(activity.estimatedCost, index * 30)
  }
  assert.deepEqual(summarizeCosts(draft.days.flatMap(day => day.activities)), { total: 300, unknown: 0 })
  const record = { draft: structuredClone(draft), version: 1 }
  assert.deepEqual(validateTripRecord(record).draft, draft)
})

test('多版本、表格、紧凑标题、预约建议和长备注原样传递', async t => {
  const source = ['# 杭州 3 天 2 晚', '亲子版', '> ## 🗓️ Day 1', '| 时间 | 安排 |', '| 09:30 | 灵隐寺 |',
    '摄影版', '第一天西湖晨景', 'D2 龙井村', '第3天 雷峰夕照', '西溪船票需要提前预约。', '补充建议'.repeat(600)].join('\n')
  const result = japanPlan()
  result.trip = { ...japanTrip, destination: '杭州', days: 3 }
  result.days.length = 3
  result.days[0].activities[0] = { title: '亲子版 · 灵隐寺', time: '09:30', location: '灵隐寺',
    estimatedCost: 180, notes: '摄影版可先拍西湖晨景。西溪船票需提前预约。' }
  const endpoint = stubImport(t, result)
  const draft = await createChatDraft(endpoint, source)
  assert.equal(endpoint.mock.calls[0].arguments[1].body.source, source)
  const { id, ...activity } = draft.days[0].activities[0]
  assert.ok(id)
  assert.deepEqual(activity, result.days[0].activities[0])
})

test('补全以已编辑的账号行程为依据，保留原稿和元数据并生成独立活动 ID', async t => {
  const old = japanPlan()
  old.id = 'existing'
  const activity = old.days[0].activities[0]
  Object.assign(activity, { id: 'old-activity', title: question, time: '', location: '', estimatedCost: null,
    notes: '自己加的约束：第一晚住东京站附近。' })
  old.days[1].activities = []
  old.ledger = '独立账本'
  const before = structuredClone(old)
  assert.equal(needsItineraryCompletion(old), true)
  const endpoint = stubImport(t, japanPlan())
  const draft = await completeSavedDraft(endpoint, old)
  assert.deepEqual(old, before)
  const { source, trip } = endpoint.mock.calls[0].arguments[1].body
  assert.deepEqual(trip, japanTrip)
  assert.deepEqual(JSON.parse(source)[0].activities[0].notes, activity.notes)
  assert.ok(!source.includes('old-activity') && !source.includes('独立账本'))
  assert.notEqual(draft.id, old.id)
  assert.notEqual(draft.days[0].activities[0].id, activity.id)
  assert.equal(needsItineraryCompletion(draft), false)
})

test('结果缺天、缺活动或字段仍为空时不产生草稿，免费和未知分开处理', async t => {
  const result = japanPlan()
  const endpoint = stubImport(t, result)
  for (const invalid of [{ time: '25:00' }, { location: ' 待定 ' }, { estimatedCost: null },
    { estimatedCost: -1 }, { estimatedCost: 1.5 }, { title: '  ' }]) {
    result.days[0].activities[0] = { ...japanPlan().days[0].activities[0], ...invalid }
    await assert.rejects(createChatDraft(endpoint, question), /完整|缺少/)
  }
  result.days[0].activities = []
  await assert.rejects(createChatDraft(endpoint, question), /缺少/)
  result.days.pop()
  await assert.rejects(createChatDraft(endpoint, question), /完整/)
})

test('无法导入和超长原文显式提示，用户可以重试', async t => {
  const endpoint = t.mock.fn(async () => { throw Object.assign(new Error('请稍后重试。'), { status: 502 }) })
  await assert.rejects(createChatDraft(endpoint, '  '), /先生成/)
  await assert.rejects(createChatDraft(endpoint, '日'.repeat(80_001)), /过长/)
  assert.equal(endpoint.mock.callCount(), 0)
  await assert.rejects(createChatDraft(endpoint, question), /稍后重试/)
  endpoint.mock.mockImplementation(async () => { throw Object.assign(new Error('找不到接口'), { status: 404 }) })
  await assert.rejects(createChatDraft(endpoint, question), /新版后端/)
  endpoint.mock.mockImplementation(async () => japanPlan())
  assert.equal((await createChatDraft(endpoint, question)).days.length, 5)
})

test('攻略没有逐日安排时原文可分段完整回读，后续整理沿用原文与问题', async t => {
  const source = ' '.repeat(499) + '🌿\n# 滇西北自驾攻略\r\n'
    + '## 预约与天气\n出发前确认路况、停车点及船票。\n'.repeat(240)
  const context = '大理洱海和香格里拉冬天自驾怎么安排？'
  const draft = createChatSourceDraft(source, context)
  assert.equal(draft.trip.destination, '滇西北自驾攻略')
  assert.ok(draft.days.length > 1)
  assert.ok(draft.days.every(day => day.activities.length <= 12
    && day.activities.every(activity => activity.notes.length <= 500 && activity.notes.isWellFormed())))
  assert.equal(readChatSource(JSON.parse(JSON.stringify(draft))), source)
  assert.equal(needsItineraryCompletion(draft), true)
  const endpoint = stubImport(t, japanPlan())
  const result = await completeSavedDraft(endpoint, draft)
  assert.deepEqual(endpoint.mock.calls[0].arguments[1].body, { source, question: context })
  assert.notEqual(result.id, draft.id)
  assert.equal(readChatSource(result), '')
})
