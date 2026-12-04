<template>
  <article class="trip-day" :aria-labelledby="`day-heading-${day.dayNumber}`">
    <div class="day-header">
      <h3 :id="`day-heading-${day.dayNumber}`">第 {{ day.dayNumber }} 天</h3>
      <button
        ref="replanButton"
        type="button"
        class="trip-button"
        :disabled="busy"
        :aria-expanded="showReplan"
        :aria-label="`AI 重排第 ${day.dayNumber} 天`"
        @click="toggleReplan"
      >AI 重排</button>
    </div>

    <label class="trip-field">
      <span>当天主题</span>
      <input
        :value="day.title"
        :disabled="pending"
        maxlength="100"
        placeholder="例如：老街与川菜"
        @input="updateDay({ title: $event.target.value })"
      />
    </label>

    <form v-if="showReplan" class="replan-form" @submit.prevent="submitReplan">
      <label class="trip-field">
        <span>调整要求（选填）</span>
        <textarea
          ref="replanInput"
          v-model="instructions"
          rows="2"
          maxlength="500"
          placeholder="例如：下午换成室内活动，晚餐安排在住处附近"
          :disabled="busy"
        ></textarea>
      </label>
      <button type="submit" class="trip-button primary" :disabled="busy">
        {{ pending ? '重排中…' : '生成这一天' }}
      </button>
    </form>
    <p v-if="replan?.status === 'error'" class="trip-error" role="alert">{{ replan.message }}</p>
    <p v-else-if="replan?.status === 'success'" class="trip-feedback" role="status">这一天的安排已更新。</p>

    <ol v-if="day.activities.length" class="activity-list">
      <li v-for="(activity, index) in day.activities" :key="activity.id" class="activity">
        <div class="activity-fields">
          <label class="trip-field">
            <span>时间</span>
            <input type="time" :value="activity.time" :disabled="pending"
              @input="updateActivity(index, 'time', $event.target.value)" />
          </label>
          <label class="trip-field activity-title">
            <span>活动名称</span>
            <input :value="activity.title" :disabled="pending" maxlength="120" placeholder="填写活动"
              @input="updateActivity(index, 'title', $event.target.value)" />
          </label>
          <label class="trip-field">
            <span>地点</span>
            <input :value="activity.location" :disabled="pending" maxlength="120" placeholder="选填"
              @input="updateActivity(index, 'location', $event.target.value)" />
          </label>
          <label class="trip-field">
            <span>预计费用（元）</span>
            <input type="number" min="0" :max="maxEstimatedCost" step="1"
              :value="activity.estimatedCost ?? ''" :disabled="pending" placeholder="待估算"
              @input="updateCost(index, $event)" @change="updateCost(index, $event)" />
          </label>
          <label class="trip-field activity-notes">
            <span>备注</span>
            <textarea :value="activity.notes" :disabled="pending" rows="2" maxlength="500" placeholder="选填"
              @input="updateActivity(index, 'notes', $event.target.value)"></textarea>
          </label>
        </div>
        <div class="activity-actions">
          <button type="button" class="trip-button small" :disabled="pending || index === 0"
            :aria-label="`上移第 ${index + 1} 项活动`" @click="moveActivity(index, -1)">上移</button>
          <button type="button" class="trip-button small" :disabled="pending || index === day.activities.length - 1"
            :aria-label="`下移第 ${index + 1} 项活动`" @click="moveActivity(index, 1)">下移</button>
          <button type="button" class="trip-button small remove" :disabled="pending"
            :aria-label="`移除第 ${index + 1} 项活动`" @click="removeActivity(index)">移除</button>
        </div>
      </li>
    </ol>
    <p v-else class="trip-feedback">当天还没有活动。</p>

    <div class="day-footer">
      <button type="button" class="trip-button"
        :disabled="pending || day.activities.length >= maxActivitiesPerDay" @click="addActivity">＋ 添加活动</button>
      <p class="trip-feedback" aria-live="polite">
        当天已估算 <strong>{{ formatCost(cost.total) }}</strong>
        <span v-if="cost.unknown"> · {{ cost.unknown }} 项待估算</span>
      </p>
    </div>
  </article>
</template>

<script setup>
import { computed, nextTick, ref, watch } from 'vue'
import { createActivity, formatCost, maxActivitiesPerDay, maxEstimatedCost, summarizeCosts } from '../trip-planner.js'

const props = defineProps({
  day: { type: Object, required: true },
  replan: { type: Object, default: null },
  busy: Boolean
})
const emit = defineEmits(['update', 'replan'])
const showReplan = ref(false)
const instructions = ref('')
const replanInput = ref(null)
const replanButton = ref(null)
const pending = computed(() => props.replan?.status === 'pending')
const cost = computed(() => summarizeCosts(props.day.activities))

watch(() => props.replan?.status, async (status) => {
  if (status === 'success') {
    const returnFocus = showReplan.value
    showReplan.value = false
    instructions.value = ''
    await nextTick()
    if (returnFocus) replanButton.value?.focus()
  }
})

async function toggleReplan() {
  showReplan.value = !showReplan.value
  if (showReplan.value) {
    await nextTick()
    replanInput.value?.focus()
  }
}

function submitReplan() {
  if (!props.busy) emit('replan', instructions.value.trim())
}

function updateDay(changes) {
  emit('update', { ...props.day, ...changes })
}

function updateActivity(index, field, value) {
  const activities = [...props.day.activities]
  const activity = activities[index]
  const updated = { ...activity, [field]: value }
  const changesPlace = field === 'location' || (field === 'title' && !activity.location.trim())
  if (changesPlace && activity.coordinates && activity[field].trim() !== value.trim()) updated.coordinates = null
  activities[index] = updated
  updateDay({ activities })
}

function updateCost(index, event) {
  const input = event.target
  if (event.type === 'input' && !input.validity.valid) return
  const amount = input.valueAsNumber
  const cost = Number.isFinite(amount) ? Math.min(maxEstimatedCost, Math.max(0, Math.round(amount))) : null
  if (event.type === 'change') input.value = cost ?? ''
  if (cost !== props.day.activities[index].estimatedCost) updateActivity(index, 'estimatedCost', cost)
}

function addActivity() {
  updateDay({ activities: [...props.day.activities, createActivity()] })
}

function removeActivity(index) {
  updateDay({ activities: props.day.activities.filter((_, activityIndex) => activityIndex !== index) })
}

function moveActivity(index, offset) {
  const activities = [...props.day.activities]
  const [activity] = activities.splice(index, 1)
  activities.splice(index + offset, 0, activity)
  updateDay({ activities })
}
</script>

<style scoped>
.trip-day {
  display: grid;
  gap: 16px;
  min-width: 0;
  padding: clamp(14px, 3vw, 24px);
  background: #fff;
  border: 1px solid var(--line);
  border-radius: 16px;
}

.day-header,
.day-footer,
.activity-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.day-header,
.day-footer {
  justify-content: space-between;
}

.day-header h3 {
  color: var(--blue-hover);
  font-size: 19px;
}

.replan-form {
  display: grid;
  gap: 12px;
  justify-items: start;
  padding: 14px;
  background: var(--surface-accent);
  border-radius: 10px;
}

.replan-form .trip-field {
  width: 100%;
}

.activity-list {
  display: grid;
  gap: 10px;
  list-style: none;
}

.activity {
  min-width: 0;
  padding: 12px;
  background: var(--surface-subtle);
  border: 1px solid var(--line);
  border-radius: 10px;
}

.activity-fields {
  display: grid;
  grid-template-columns: minmax(100px, 0.8fr) repeat(2, minmax(0, 1.5fr)) minmax(105px, 0.8fr);
  gap: 10px;
}

.activity-notes {
  grid-column: 1 / -1;
}

.activity-actions {
  justify-content: flex-end;
  margin-top: 9px;
}

@media (max-width: 640px) {
  .activity-fields {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
