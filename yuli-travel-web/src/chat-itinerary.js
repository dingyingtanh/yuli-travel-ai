import { createDraft, maxActivitiesPerDay, maxEstimatedCost, requestItinerary } from './trip-planner.js'

const clockTime = /^(?:[01]\d|2[0-3]):[0-5]\d$/
const placeholderPlace = /^(?:无|待定|未知|待补充|未指定|不详|待确认|选填|暂无|N\/A|TBD|[-—]+)$/i
const sourceDayTitle = '旅行问答原文'
const sourceActivityTitle = '问答原文'
const noteLimit = 500
const maxDays = 14

/** 旧草稿允许留白。用于判断是否显示补全入口，以及防止将残缺结果当作补全成功。 */
export function needsItineraryCompletion(draft) {
  return !draft.days?.length || draft.days.some(day => !day.title?.trim() || !day.activities?.length
    || day.activities.length > maxActivitiesPerDay
    || day.activities.some(activity => !activity.title?.trim() || !clockTime.test(activity.time)
      || !activity.location?.trim() || placeholderPlace.test(activity.location.trim())
      || !Number.isInteger(activity.estimatedCost) || activity.estimatedCost < 0 || activity.estimatedCost > maxEstimatedCost))
}

async function importDraft(request, body) {
  if (!body.source.trim()) throw new Error('请先生成一份旅行方案。')
  if (body.source.length > 80_000 || (body.question?.length ?? 0) > 4_000) {
    throw new Error('方案过长，请拆分成较短的行程后重试。')
  }

  const result = await requestItinerary(request, '/from-chat', body)
  const trip = body.trip ?? result.trip
  if (!trip || typeof trip.destination !== 'string' || !trip.destination.trim()
    || !Number.isInteger(trip.days) || trip.days < 1 || trip.days > 14
    || !Number.isInteger(trip.travelers) || trip.travelers < 1 || trip.travelers > 30
    || typeof trip.preferences !== 'string'
    || (trip.budget !== null && (!Number.isInteger(trip.budget) || trip.budget < 0 || trip.budget > maxEstimatedCost))) {
    throw new Error('未收到完整的旅行信息，请重试。')
  }
  const draft = createDraft(trip, result)
  if (needsItineraryCompletion(draft)) {
    throw new Error('部分活动仍缺少时间、地点或费用估算，请重试。')
  }
  return draft
}

/** 使用完整问答作为整理依据，避免把开场问题、整段说明或表格行直接写成活动。 */
export function createChatDraft(request, content, question = '') {
  return importDraft(request, { source: content, question })
}

/** 沿用行程草稿和备注字段保存原文。分段只用于存储，规划页串联展示。 */
export function createChatSourceDraft(content, question = '') {
  if (!content.trim()) throw new Error('没有可保存的问答原文。')
  const days = []
  for (let offset = 0; offset < content.length;) {
    if (!days.length || days.at(-1).activities.length === maxActivitiesPerDay) {
      if (days.length === maxDays) throw new Error('原文超出一份草稿的容量，请分段保存。')
      days.push({ dayNumber: days.length + 1, title: sourceDayTitle, activities: [] })
    }
    let end = offset + noteLimit
    if (/[\uD800-\uDBFF]/.test(content.charAt(end - 1)) && /[\uDC00-\uDFFF]/.test(content.charAt(end))) end -= 1
    days.at(-1).activities.push({
      title: sourceActivityTitle, time: '', location: '', notes: content.slice(offset, end), estimatedCost: null
    })
    offset = end
  }
  const heading = content.match(/^ {0,3}#[ \t]+(.+)$/m)?.[1]?.replace(/\*\*|__/g, '').trim()
  const destination = [...(heading || question.trim().split(/\r?\n/)[0] || sourceDayTitle)].slice(0, 40).join('')
  const preferences = [...question.trim()].slice(0, 250).join('')
  return createDraft({ destination, days: days.length, travelers: 2, budget: null, preferences }, { days })
}

/** 只有专用于保存原文的草稿才按原文方式打开。 */
export function readChatSource(draft) {
  if (!draft?.days?.length || !draft.days.every(day => day.title === sourceDayTitle && day.activities.length
    && day.activities.every(activity => activity.title === sourceActivityTitle && !activity.time && !activity.location
      && activity.estimatedCost === null))) return ''
  return draft.days.flatMap(day => day.activities.map(activity => activity.notes)).join('')
}

/** 只发送每日安排和旅行参数。副本拥有独立的活动 ID、账本与清单。 */
export function completeSavedDraft(request, draft) {
  const source = readChatSource(draft)
  if (source) return createChatDraft(request, source, draft.trip.preferences)
  const days = draft.days.map(({ dayNumber, title, activities }) => ({
    dayNumber,
    title,
    activities: activities.map(({ title, time, location, notes, estimatedCost, costCategory, coordinates }) => ({
      title, time, location, notes, estimatedCost, costCategory, coordinates
    }))
  }))
  const { destination, days: dayCount, travelers, budget, preferences, planningStyle } = draft.trip
  return importDraft(request, {
    source: JSON.stringify(days),
    trip: { destination, days: dayCount, travelers, budget, preferences, ...(planningStyle && { planningStyle }) }
  })
}
