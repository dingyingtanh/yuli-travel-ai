import { createActivity, maxEstimatedCost } from './trip-planner.js'
import { hasRouteCoordinates } from './trip-route.js'

const timePattern = /^(?:[01]\d|2[0-3]):[0-5]\d$/
const costCategories = new Set(['transport', 'lodging', 'tickets', 'food', 'other'])
export const maxCopilotExtraCost = 2_147_483_647

function validCost(cost) {
  return cost === null || (Number.isInteger(cost) && cost >= 0 && cost <= maxEstimatedCost)
}

export function normalizeCopilotConstraints(raw, day) {
  const activities = new Set(day.activities.map(activity => activity.id))
  if (!raw || (raw.earliestTime !== null && (typeof raw.earliestTime !== 'string' || !timePattern.test(raw.earliestTime)))
    || (raw.maxExtraCost !== null && (!Number.isInteger(raw.maxExtraCost)
      || raw.maxExtraCost < 0 || raw.maxExtraCost > maxCopilotExtraCost))
    || !Array.isArray(raw.lockedActivityIds)
    || !raw.lockedActivityIds.every(id => activities.has(id))
    || new Set(raw.lockedActivityIds).size !== raw.lockedActivityIds.length) {
    throw new Error('调整条件无效，请检查时间、不调整的活动和费用上限。')
  }
  return {
    earliestTime: raw.earliestTime,
    lockedActivityIds: [...raw.lockedActivityIds],
    maxExtraCost: raw.maxExtraCost
  }
}

export function copilotRequestBody(draft, day, instruction, constraints) {
  const { destination, days, travelers, budget, preferences, planningStyle } = draft.trip
  if (day.activities.some(activity => !activity.title.trim() || !timePattern.test(activity.time))) {
    throw new Error('请先在行程安排中填写当天每项活动的名称和时间。')
  }
  const activities = day.activities.map(({ id, time, title, location, estimatedCost, costCategory, coordinates }) => ({
    id, time, title, location, estimatedCost, costCategory,
    coordinates: coordinates && { latitude: coordinates.latitude, longitude: coordinates.longitude }
  }))
  return {
    trip: { destination, days, travelers, budget, preferences, planningStyle },
    day: { dayNumber: day.dayNumber, title: day.title.trim() || `第 ${day.dayNumber} 天`, activities },
    instruction,
    ...(constraints && { constraints })
  }
}

function invalidPreview() {
  return new Error('没有收到完整的调整预览，请重新生成。')
}

function normalizeReplacement(activity) {
  if (!activity || typeof activity.time !== 'string' || !timePattern.test(activity.time)
    || typeof activity.title !== 'string' || !activity.title.trim() || activity.title.length > 120
    || typeof activity.location !== 'string' || activity.location.length > 120
    || (activity.notes != null && (typeof activity.notes !== 'string' || activity.notes.length > 500))
    || !validCost(activity.estimatedCost)
    || (activity.costCategory != null && !costCategories.has(activity.costCategory))
    || (activity.coordinates != null && !hasRouteCoordinates(activity.coordinates))) {
    throw invalidPreview()
  }
  const { time, title, location, notes, estimatedCost, costCategory, coordinates } = activity
  return {
    time, title, location, notes: notes ?? '', estimatedCost,
    costCategory: costCategory ?? null,
    coordinates: coordinates ? { latitude: coordinates.latitude, longitude: coordinates.longitude } : null
  }
}

/** 根据原活动 ID 对照预览，移动只修改时间，替换会在应用时创建新 ID。 */
export function createCopilotPreview(raw, day, constraints) {
  const originals = new Map(day.activities.map((activity, index) => [activity.id, { activity, index }]))
  if (raw?.status !== 'ready' || !Array.isArray(raw.order) || raw.order.length !== day.activities.length
    || new Set(raw.order).size !== originals.size || !raw.order.every(id => originals.has(id))
    || !Array.isArray(raw.changes) || !raw.changes.length
    || (raw.costDelta !== null && !Number.isSafeInteger(raw.costDelta))
    || !Array.isArray(raw.warnings) || !raw.warnings.every(warning => typeof warning === 'string')) {
    throw invalidPreview()
  }

  const changes = new Map()
  const locked = new Set(constraints.lockedActivityIds)
  let costDelta = 0
  for (const change of raw.changes) {
    if (!originals.has(change?.activityId) || locked.has(change.activityId) || changes.has(change.activityId)) {
      throw invalidPreview()
    }
    if (change.type === 'replace') {
      const after = normalizeReplacement(change.activity)
      const before = originals.get(change.activityId).activity
      costDelta = costDelta === null || before.estimatedCost === null || after.estimatedCost === null
        ? null : costDelta + after.estimatedCost - before.estimatedCost
      changes.set(change.activityId, { type: 'replace', after })
    } else if (change.type === 'move' && typeof change.activity?.time === 'string' && timePattern.test(change.activity.time)) {
      changes.set(change.activityId, {
        type: 'move',
        after: { ...originals.get(change.activityId).activity, time: change.activity.time }
      })
    } else {
      throw invalidPreview()
    }
  }

  const entries = raw.order.map((id, newIndex) => {
    const { activity: before, index } = originals.get(id)
    const { type, after = before } = changes.get(id) ?? {}
    return {
      id, before, after, from: index + 1, to: newIndex + 1,
      type: type ?? (index === newIndex ? 'keep' : 'reorder')
    }
  })
  if (costDelta !== raw.costDelta
    || entries.some((entry, index) => index > 0 && entries[index - 1].after.time >= entry.after.time)) {
    throw invalidPreview()
  }
  if ((constraints.earliestTime !== null
      && entries.some(entry => changes.has(entry.id) && entry.after.time < constraints.earliestTime))
    || (constraints.maxExtraCost !== null && (costDelta === null || costDelta > constraints.maxExtraCost))) {
    throw new Error('调整预览超出了已确认的条件，请重新生成。')
  }
  return { entries, costDelta, warnings: raw.warnings }
}

export function materializeCopilotDay(day, preview) {
  return {
    ...day,
    activities: preview.entries.map(entry => entry.type === 'replace' ? createActivity(entry.after) : entry.after)
  }
}
