<template>
  <section class="disruption-panel" aria-labelledby="disruption-title">
    <header>
      <h2 id="disruption-title">突发行程调整</h2>
      <p class="trip-feedback">选择一项受影响的活动，先核对替代建议以及时间和费用变化。</p>
    </header>

    <form class="disruption-form" @submit.prevent="generatePreview">
      <fieldset :disabled="loading || busy">
        <label class="trip-field">
          <span>日期</span>
          <select v-model.number="dayNumber" class="disruption-select">
            <option v-for="day in draft.days" :key="day.dayNumber" :value="day.dayNumber">
              第 {{ day.dayNumber }} 天
            </option>
          </select>
        </label>
        <label class="trip-field">
          <span>受影响的活动</span>
          <select v-model="activityId" class="disruption-select" :disabled="!selectedDay?.activities.length">
            <option v-if="!selectedDay?.activities.length" value="">这一天还没有活动</option>
            <option v-for="activity in selectedDay?.activities" :key="activity.id" :value="activity.id">
              {{ activity.time }} {{ activity.title || '待命名活动' }}
            </option>
          </select>
        </label>
        <label class="trip-field">
          <span>调整原因</span>
          <select v-model="reason" class="disruption-select">
            <option value="rain">下雨</option>
            <option value="closed">闭馆或停业</option>
            <option value="late">晚到</option>
          </select>
        </label>
        <label v-if="reason === 'late'" class="trip-field">
          <span>最早可开始时间</span>
          <input v-model="arrival" type="time" required />
        </label>
        <label class="trip-field wide">
          <span>补充偏好（选填）</span>
          <textarea v-model.trim="preferences" maxlength="160" rows="2"
            placeholder="例如：想在原地点附近，适合老人同行"></textarea>
        </label>
      </fieldset>
      <button type="submit" class="trip-button primary" :disabled="!canGenerate">
        {{ loading ? '正在查找替代活动…' : '预览调整' }}
      </button>
    </form>
    <p v-if="error" class="trip-error" role="alert">{{ error }}</p>
    <p v-if="notice" class="trip-feedback" role="status">{{ notice }}</p>

    <div v-if="preview" class="disruption-preview">
      <h3>调整预览</h3>
      <div class="disruption-comparison">
        <article v-for="{ label, activity } in comparison" :key="label" class="disruption-option">
          <h4>{{ label }}</h4>
          <strong>{{ activity.title || '待命名活动' }}</strong>
          <p v-if="activity.location">{{ activity.location }}</p>
          <p>{{ activity.time || '时间待定' }} · {{ showCost(activity.estimatedCost) }}</p>
          <p v-if="activity.notes" class="trip-feedback">{{ activity.notes }}</p>
        </article>
      </div>
      <dl class="disruption-impact">
        <div>
          <dt>开始时间</dt>
          <dd>{{ impact.time }}</dd>
        </div>
        <div>
          <dt>预计费用</dt>
          <dd>{{ impact.cost }}</dd>
        </div>
      </dl>
      <form class="disruption-apply" @submit.prevent="applyPreview">
        <label class="trip-field">
          <span>替代活动时间</span>
          <input v-model="proposedTime" type="time" :min="preview.earliest || undefined" required />
        </label>
        <button type="submit" class="trip-button primary" :disabled="busy || !!scheduleError">应用调整</button>
      </form>
      <p v-if="scheduleError" class="trip-error" role="alert">{{ scheduleError }}</p>
      <p v-else-if="transferWarning" class="trip-feedback" role="status">{{ transferWarning }}</p>
      <p class="trip-feedback">出发前请核实替代地点的开放和预约情况。</p>
    </div>
  </section>
</template>

<script setup>
import { computed, ref, shallowRef, watch } from 'vue'
import { createReplannedDay, formatCost, requestItinerary } from '../trip-planner.js'
import { useSessionRequest } from '../api-session.js'
import { inspectTripRoute, routeModes } from '../trip-route.js'

const request = useSessionRequest()
const props = defineProps({
  draft: { type: Object, required: true },
  applyChange: { type: Function, required: true },
  busy: Boolean
})

const dayNumber = ref(props.draft.days.find(day => day.activities.length)?.dayNumber ?? 1)
const activityId = ref('')
const reason = ref('rain')
const arrival = ref('')
const preferences = ref('')
const proposedTime = ref('')
const loading = ref(false)
const error = ref('')
const notice = ref('')
const preview = shallowRef(null)
const selectedDay = computed(() => props.draft.days.find(day => day.dayNumber === dayNumber.value))
const selectedActivity = computed(() => selectedDay.value?.activities.find(activity => activity.id === activityId.value))
const canGenerate = computed(() => !!selectedActivity.value && !loading.value && !props.busy
  && (reason.value !== 'late' || isTime(arrival.value)))

watch(selectedDay, (day) => {
  if (!day?.activities.some(activity => activity.id === activityId.value)) {
    activityId.value = day?.activities[0]?.id ?? ''
  }
}, { immediate: true })

watch([dayNumber, activityId, reason, arrival, preferences], () => {
  preview.value = null
  error.value = ''
})

const comparison = computed(() => preview.value ? [
  { label: '原活动', activity: preview.value.original },
  { label: '建议替代', activity: { ...preview.value.replacement, time: proposedTime.value } }
] : [])

const impact = computed(() => {
  if (!preview.value) return { cost: '', time: '' }
  const { original, replacement } = preview.value
  return {
    time: isTime(original.time) && isTime(proposedTime.value)
      ? timeDifference(original.time, proposedTime.value)
      : '原时间或替代时间待定',
    cost: original.estimatedCost === null || replacement.estimatedCost === null
      ? '费用差额待估算'
      : costDifference(original.estimatedCost, replacement.estimatedCost)
  }
})

const scheduleError = computed(() => {
  if (!preview.value) return ''
  const { sourceDay, original, earliest } = preview.value
  if (selectedDay.value !== sourceDay) return '当天行程已有改动，请重新生成预览。'
  if (!isTime(proposedTime.value)) return '请填写替代活动的时间。'
  if (earliest && proposedTime.value < earliest) return '请选择最早可开始时间或更晚的时间。'
  if (sourceDay.activities.some(activity => activity.id !== original.id && activity.time === proposedTime.value)) {
    return '替代活动与当天另一项安排同一时间，请调整后再应用。'
  }
  return ''
})

const proposedDay = computed(() => {
  if (!preview.value) return null
  const { sourceDay, original, replacement } = preview.value
  const revisedActivity = { ...replacement, time: proposedTime.value }
  const activities = sourceDay.activities.filter(activity => activity.id !== original.id)
  const previousIndex = sourceDay.activities.indexOf(original)
  const laterIndex = activities.findIndex(activity => activity.time && activity.time > revisedActivity.time)
  const insertAt = revisedActivity.time === original.time ? previousIndex : laterIndex
  const index = insertAt < 0 ? activities.length : insertAt
  activities.splice(index, 0, revisedActivity)
  return { day: { ...sourceDay, activities }, index }
})

const transferWarning = computed(() => {
  if (scheduleError.value || !proposedDay.value) return ''
  const { day, index } = proposedDay.value
  const { legs } = inspectTripRoute(day.activities, routeModes.walking.speed)
  const tight = [legs[index - 1], legs[index]].find(leg => leg?.tight)
  return tight
    ? `相邻活动只间隔 ${tight.gap} 分钟，步行通勤估算为 ${tight.minutes} 分钟。请核对时间或交通方式。`
    : ''
})

function isTime(value) {
  return /^(?:[01]\d|2[0-3]):[0-5]\d$/.test(value)
}

function minutes(time) {
  const [hours, mins] = time.split(':').map(Number)
  return hours * 60 + mins
}

function timeDifference(from, to) {
  const difference = minutes(to) - minutes(from)
  if (difference === 0) return '保持原时间'
  return `${difference > 0 ? '推迟' : '提前'} ${Math.abs(difference)} 分钟`
}

function costDifference(from, to) {
  const difference = to - from
  if (difference === 0) return '保持原费用'
  return `${difference > 0 ? '增加' : '节省'} ${formatCost(Math.abs(difference))}`
}

function showCost(cost) {
  return cost === null ? '费用待估算' : formatCost(cost)
}

async function generatePreview() {
  if (!canGenerate.value) return
  const sourceDay = selectedDay.value
  const original = selectedActivity.value
  if (!isTime(original.time) || !original.title.trim()) {
    error.value = '请先在「行程安排」中填写原活动名称和时间。'
    return
  }

  preview.value = null
  error.value = ''
  notice.value = ''
  loading.value = true
  const affectedReason = reason.value
  const earliest = affectedReason === 'late' ? arrival.value : ''
  const instructionByReason = {
    rain: '因下雨，请选择附近适合室内的活动，尽量保留原时间和预算。',
    closed: '原地点已闭馆或停业，请到不同地点安排类似活动。',
    late: `旅客晚到，最早可在 ${earliest} 开始。可保留原活动并顺延，或推荐耗时更少的活动。`
  }
  const occupied = sourceDay.activities.filter(activity => activity.id !== original.id)
    .map(activity => `${activity.time} ${activity.title}`).join('、').slice(0, 160)
  const instructions = [
    '只返回一项用于替换所给活动的建议。尽量沿用其预算和所在区域，避免重复安排或与其他活动时间重叠。',
    instructionByReason[affectedReason],
    occupied && `其他已安排活动：${occupied}`,
    preferences.value && `用户偏好：${preferences.value}`
  ].filter(Boolean).join('\n')
  const { time, title, location, notes, estimatedCost, costCategory, coordinates } = original

  try {
    const response = await requestItinerary(request, '/replan-day', {
      trip: props.draft.trip,
      day: {
        dayNumber: sourceDay.dayNumber,
        title: sourceDay.title.trim() || `第 ${sourceDay.dayNumber} 天`,
        activities: [{ time, title, location, notes, estimatedCost, costCategory, coordinates }]
      },
      instructions
    })
    const revised = createReplannedDay(response, sourceDay.dayNumber)
    if (revised.activities.length !== 1) throw new Error('AI 返回了多项活动，请重新生成预览。')
    const replacement = revised.activities[0]
    if (affectedReason === 'closed' && sameVenue(original, replacement)) {
      throw new Error('建议仍安排在原地点，请重试以获取不同地点。')
    }
    if (selectedDay.value !== sourceDay) throw new Error('当天行程已有改动，请重新生成预览。')
    proposedTime.value = replacement.time
    preview.value = { sourceDay, original, replacement, earliest }
  } catch (failure) {
    error.value = failure.message || '暂时无法生成替代活动，请重试。'
  } finally {
    loading.value = false
  }
}

function sameName(left, right) {
  const normalized = left.trim().normalize('NFKC').toLowerCase()
  return !!normalized && normalized === right.trim().normalize('NFKC').toLowerCase()
}

function sameVenue(original, replacement) {
  const { legs } = inspectTripRoute([original, replacement], routeModes.walking.speed)
  const distance = legs[0].distance
  if (distance !== null && distance < 0.01) return true
  if (original.location.trim() && replacement.location.trim()) return sameName(original.location, replacement.location)
  return sameName(original.title, replacement.title)
}

async function applyPreview() {
  if (!proposedDay.value || scheduleError.value || props.busy) return
  try {
    await props.applyChange(props.draft.id, preview.value.sourceDay, proposedDay.value.day)
    preview.value = null
    error.value = ''
    notice.value = '替代活动已应用到当天行程。'
  } catch (failure) {
    error.value = failure.message || '无法应用调整，请重新生成预览。'
  }
}
</script>

<style scoped>
.disruption-panel,
.disruption-preview {
  display: grid;
  min-width: 0;
  gap: 15px;
}

.disruption-panel {
  padding: clamp(14px, 3vw, 24px);
  background: #fff;
  border: 1px solid var(--line);
  border-radius: 16px;
}

.disruption-panel h2,
.disruption-preview h3 {
  color: var(--blue-hover);
}

.disruption-panel h2 {
  margin-bottom: 4px;
  font-size: 21px;
}

.disruption-form,
.disruption-form fieldset {
  display: grid;
  gap: 12px;
  min-width: 0;
}

.disruption-form {
  justify-items: start;
}

.disruption-form fieldset {
  width: 100%;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  border: 0;
}

.disruption-form .wide {
  grid-column: 1 / -1;
}

.disruption-select {
  width: 100%;
  min-width: 0;
  min-height: 40px;
  padding: 8px 10px;
  color: var(--ink);
  font: inherit;
  font-size: 16px;
  background: #fff;
  border: 1px solid var(--control-line);
  border-radius: 7px;
}

.disruption-comparison {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.disruption-option {
  display: grid;
  align-content: start;
  gap: 4px;
  padding: 12px;
  background: var(--surface-subtle);
  border-radius: 10px;
  overflow-wrap: anywhere;
}

.disruption-option h4,
.disruption-impact dt {
  color: var(--muted);
  font-size: 14px;
}

.disruption-impact,
.disruption-apply {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  gap: 10px 22px;
}

.disruption-impact dd {
  margin-top: 3px;
  font-weight: 700;
}

@media (max-width: 420px) {
  .disruption-form fieldset,
  .disruption-comparison {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
