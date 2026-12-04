const currency = new Intl.NumberFormat('zh-CN', {
  style: 'currency',
  currency: 'CNY',
  maximumFractionDigits: 0
})

export const maxEstimatedCost = 9_999_999
export const maxActivitiesPerDay = 12
export const planningStyles = Object.freeze({
  budget: '省钱版',
  relaxed: '轻松版',
  family: '亲子版'
})

export function createLocalId() {
  return globalThis.crypto?.randomUUID?.() ?? `${Date.now()}-${Math.random().toString(36).slice(2)}`
}

export function createActivity(activity = {}) {
  return {
    time: '09:00',
    title: '',
    location: '',
    notes: '',
    estimatedCost: null,
    ...activity,
    id: createLocalId()
  }
}

function createDay(day) {
  return { ...day, activities: day.activities.map(createActivity) }
}

export function createDraft(trip, itinerary) {
  if (!Array.isArray(itinerary?.days) || itinerary.days.length !== trip.days
    || !itinerary.days.every((day, index) => isDay(day) && day.dayNumber === index + 1)) {
    throw new Error('没有收到完整的行程，请重试。')
  }
  return { id: createLocalId(), createdAt: Date.now(), trip, days: itinerary.days.map(createDay) }
}

/** 服务端同时提供草稿和修订号，旧浏览器记录没有可验证的归属。 */
export function validateTripRecord(record) {
  if (!isDraft(record?.draft) || !Number.isSafeInteger(record.version) || record.version < 0) {
    throw new Error('服务器返回的行程记录不完整，请重新载入。')
  }
  return record
}

function isDraft(draft) {
  return typeof draft?.id === 'string'
    && Number.isFinite(draft.createdAt)
    && typeof draft.trip?.destination === 'string'
    && Number.isInteger(draft.trip?.travelers)
    && typeof draft.trip?.preferences === 'string'
    && isCost(draft.trip?.budget)
    && Array.isArray(draft.days)
    && draft.days.length > 0
    && draft.trip.days === draft.days.length
    && draft.days.every((day, index) => isDraftDay(day, index + 1))
}

function isDraftDay(day, dayNumber) {
  return isDay(day) && day.dayNumber === dayNumber
    && day.activities.every(activity => typeof activity.id === 'string')
}

function isDay(day) {
  return Number.isInteger(day?.dayNumber)
    && typeof day.title === 'string'
    && Array.isArray(day.activities)
    && day.activities.every(activity => typeof activity?.time === 'string'
      && typeof activity.title === 'string'
      && typeof activity.location === 'string'
      && typeof activity.notes === 'string'
      && isCost(activity.estimatedCost))
}

function isCost(cost) {
  return cost === null || (Number.isInteger(cost) && cost >= 0 && cost <= maxEstimatedCost)
}

export function tripPath(id) {
  return '/trips/' + encodeURIComponent(id)
}

export function formatCost(cost) {
  return currency.format(cost)
}

export function summarizeCosts(activities) {
  return activities.reduce((summary, activity) => {
    if (activity.estimatedCost === null) summary.unknown += 1
    else summary.total += activity.estimatedCost
    return summary
  }, { total: 0, unknown: 0 })
}

export async function requestItinerary(request, path, body) {
  try {
    const result = await request('/ai/itineraries' + path, { method: 'POST', body, timeout: 90_000 })
    if (!result) throw new Error('没有收到有效的行程，请重试。')
    return result
  } catch (error) {
    if (error.status === 404 && path === '/from-chat') {
      throw new Error('当前后端还没有行程补全接口，请重新运行新版后端后重试。')
    }
    throw error
  }
}

export function createReplannedDay(day, dayNumber) {
  if (!isDay(day) || day.dayNumber !== dayNumber || day.activities.length === 0) {
    throw new Error('没有收到这一天的有效行程，请重试。')
  }
  return createDay(day)
}
