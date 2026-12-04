<template>
  <section class="copilot-panel" aria-labelledby="trip-copilot-title">
    <header class="copilot-header">
      <h2 id="trip-copilot-title">对话调整</h2>
      <label class="trip-field">
        <span>调整日期</span>
        <select v-model="dayNumber" class="copilot-select">
          <option v-for="day in draft.days" :key="day.dayNumber" :value="day.dayNumber">第 {{ day.dayNumber }} 天</option>
        </select>
      </label>
    </header>

    <p v-if="!saved" class="trip-feedback">草稿保存到本机后即可使用对话调整。</p>
    <p v-else-if="busy" class="trip-feedback" role="status">请等待单日重排结束。</p>
    <p v-else-if="!hasActivities" class="trip-feedback">请先给这一天添加活动。</p>

    <form class="copilot-form" @submit.prevent="requestStage('parse')">
      <label class="trip-field">
        <span>调整指令</span>
        <textarea
          v-model="instruction"
          rows="3"
          maxlength="500"
          required
          :disabled="!saved"
          placeholder="例如：把下午活动调到 14:00 以后，保留晚餐预约，费用最多增加 100 元"
        ></textarea>
      </label>
      <div>
        <button type="submit" class="trip-button primary" :disabled="blocked || !instruction.trim()">
          {{ pending === 'parse' ? '正在解析…' : '解析条件' }}
        </button>
      </div>
    </form>

    <form v-if="session" class="copilot-form copilot-card" @submit.prevent="requestStage('preview')">
      <fieldset :disabled="blocked || Boolean(preview)" class="copilot-fields">
        <legend>核对调整条件</legend>
        <div>
          <label class="trip-field">
            <span>最早开始时间</span>
            <input v-model="conditions.earliestTime" type="time" aria-describedby="copilot-earliest-help" />
          </label>
          <small id="copilot-earliest-help" class="trip-feedback">用于本次移动或替换的活动</small>
        </div>
        <label class="trip-field">
          <span>最多增加费用（元）</span>
          <input
            v-model.number="conditions.maxExtraCost"
            type="number"
            min="0"
            :max="maxCopilotExtraCost"
            step="1"
            placeholder="选填"
          />
        </label>
        <fieldset class="copilot-lock-field">
          <legend>锁定活动</legend>
          <ul class="copilot-locks">
            <li v-for="activity in session.day.activities" :key="activity.id">
              <label>
                <input v-model="conditions.lockedActivityIds" type="checkbox" :value="activity.id" />
                <span>{{ activity.time }} {{ activity.title || '待命名活动' }}</span>
              </label>
            </li>
          </ul>
        </fieldset>
      </fieldset>
      <div>
        <button v-if="!preview" type="submit" class="trip-button primary" :disabled="blocked">
          {{ pending === 'preview' ? '正在生成…' : '生成预览' }}
        </button>
        <button v-else type="button" class="trip-button" :disabled="blocked" @click="modifyConditions">修改条件</button>
      </div>
    </form>

    <section v-if="preview" class="copilot-card copilot-preview" aria-labelledby="copilot-preview-title">
      <div class="copilot-header">
        <h3 id="copilot-preview-title">调整预览</h3>
        <p class="copilot-cost">预估费用变化 · {{ costLabel }}</p>
      </div>
      <ul v-if="preview.warnings.length" class="copilot-warnings" aria-label="调整提示">
        <li v-for="(warning, index) in preview.warnings" :key="index">{{ warning }}</li>
      </ul>
      <ol v-if="changedEntries.length" class="copilot-changes">
        <li v-for="entry in changedEntries" :key="entry.id">
          <p class="copilot-change-type">{{ changeLabels[entry.type] }}</p>
          <dl class="copilot-before-after">
            <div>
              <dt>原安排 · 第 {{ entry.from }} 项</dt>
              <dd>{{ entry.before.time }} {{ entry.before.title }}</dd>
              <dd v-if="entry.before.location" class="trip-feedback">{{ entry.before.location }}</dd>
              <dd class="trip-feedback">{{ activityCostLabel(entry.before.estimatedCost) }}</dd>
            </div>
            <div>
              <dt>调整后 · 第 {{ entry.to }} 项</dt>
              <dd>{{ entry.after.time }} {{ entry.after.title }}</dd>
              <dd v-if="entry.after.location" class="trip-feedback">{{ entry.after.location }}</dd>
              <dd class="trip-feedback">{{ activityCostLabel(entry.after.estimatedCost) }}</dd>
            </div>
          </dl>
        </li>
      </ol>
      <p v-else class="trip-feedback">这份预览没有需要应用的调整。</p>
      <div>
        <button type="button" class="trip-button primary" :disabled="blocked || !changedEntries.length" @click="apply">
          应用调整
        </button>
      </div>
    </section>

    <p v-if="status" class="trip-feedback" role="status">{{ status }}</p>
    <p v-if="error" class="trip-error" role="alert">{{ error }}</p>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, reactive, ref, shallowRef, watch } from 'vue'
import { formatCost, requestItinerary } from '../trip-planner.js'
import { useSessionRequest } from '../api-session.js'
import {
  copilotRequestBody, createCopilotPreview, materializeCopilotDay, maxCopilotExtraCost, normalizeCopilotConstraints
} from '../trip-copilot.js'

const request = useSessionRequest()
const props = defineProps({
  draft: { type: Object, required: true },
  saved: Boolean,
  busy: Boolean,
  captureSource: { type: Function, required: true },
  applyAdjustment: { type: Function, required: true }
})

const dayNumber = ref(props.draft.days[0]?.dayNumber ?? null)
const selectedDay = computed(() => props.draft.days.find(day => day.dayNumber === dayNumber.value))
const hasActivities = computed(() => Boolean(selectedDay.value?.activities.length))
const instruction = ref('')
const session = shallowRef(null)
const conditions = reactive({ earliestTime: '', lockedActivityIds: [], maxExtraCost: '' })
const pending = ref(null)
const preview = shallowRef(null)
const changedEntries = computed(() => preview.value?.entries.filter(entry => entry.type !== 'keep') ?? [])
const changeLabels = { move: '移动活动', replace: '替换活动', reorder: '顺序变化' }
const applying = ref(false)
const blocked = computed(() => !props.saved || props.busy || !hasActivities.value || Boolean(pending.value) || applying.value)
const status = ref('')
const error = ref('')
let sequence = 0

const costLabel = computed(() => {
  const delta = preview.value?.costDelta
  if (delta == null) return '待估算'
  if (delta === 0) return formatCost(0)
  return `${delta > 0 ? '增加' : '减少'} ${formatCost(Math.abs(delta))}`
})

watch([dayNumber, instruction], () => {
  sequence += 1
  pending.value = null
  session.value = null
  modifyConditions()
}, { flush: 'sync' })
onBeforeUnmount(() => { sequence += 1 })

function modifyConditions() {
  preview.value = null
  status.value = ''
  error.value = ''
}

function assertSource(source, day) {
  const latest = props.captureSource(props.draft.id, day)
  if (source.revision !== latest.revision) throw new Error('当天草稿已更新，请重新解析条件。')
}

async function requestStage(stage) {
  const day = selectedDay.value
  const requestInstruction = instruction.value.trim()
  if (blocked.value || !day || !requestInstruction || (stage === 'preview' && (!session.value || preview.value))) return

  const currentSequence = ++sequence
  pending.value = stage
  modifyConditions()
  const preparedSession = session.value
  if (stage === 'parse') session.value = null

  try {
    const source = stage === 'parse' ? props.captureSource(props.draft.id, day) : preparedSession.source
    const requestConstraints = stage === 'preview'
      ? normalizeCopilotConstraints({
        earliestTime: conditions.earliestTime || null,
        lockedActivityIds: conditions.lockedActivityIds,
        maxExtraCost: conditions.maxExtraCost === '' ? null : conditions.maxExtraCost
      }, day)
      : null
    if (stage === 'preview') assertSource(source, preparedSession.day)

    const result = await requestItinerary(request, '/copilot/preview',
      copilotRequestBody(props.draft, day, requestInstruction, requestConstraints))
    if (currentSequence !== sequence) return
    assertSource(source, day)

    if (result.status === 'needs_clarification' || result.status === 'rejected') {
      status.value = typeof result.message === 'string' && result.message ? result.message : '请补充调整指令后重试。'
      return
    }
    if (stage === 'parse' && result.status === 'confirm_constraints') {
      const parsed = normalizeCopilotConstraints(result.constraints, day)
      conditions.earliestTime = parsed.earliestTime ?? ''
      conditions.lockedActivityIds = parsed.lockedActivityIds
      conditions.maxExtraCost = parsed.maxExtraCost ?? ''
      session.value = { source, day }
      status.value = typeof result.message === 'string' ? result.message : ''
      return
    }
    if (stage === 'preview' && result.status === 'ready') {
      preview.value = createCopilotPreview(result, day, requestConstraints)
      status.value = typeof result.message === 'string' ? result.message : ''
      return
    }
    throw new Error('没有收到有效的调整结果，请重试。')
  } catch (failure) {
    if (currentSequence === sequence) error.value = failure.message || '对话调整暂时不可用，请重试。'
  } finally {
    if (currentSequence === sequence) pending.value = null
  }
}

function activityCostLabel(cost) {
  return cost === null ? '费用待估算' : `费用 ${formatCost(cost)}`
}

async function apply() {
  if (blocked.value || !session.value || !preview.value || !changedEntries.value.length) return
  applying.value = true
  error.value = ''
  status.value = ''
  try {
    const { source, day } = session.value
    await props.applyAdjustment(source, day, materializeCopilotDay(day, preview.value))
    preview.value = null
    session.value = null
    status.value = `第 ${day.dayNumber} 天调整已应用并保存。`
  } catch (failure) {
    error.value = failure.message || '无法应用调整，请重试。'
  } finally {
    applying.value = false
  }
}
</script>

<style scoped>
.copilot-panel {
  display: grid;
  gap: 15px;
  min-width: 0;
  padding: clamp(14px, 3vw, 24px);
  border: 1px solid var(--line);
  border-radius: 16px;
  background: #fff;
  overflow-wrap: anywhere;
}

.copilot-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 9px;
}

.copilot-header h2,
.copilot-header h3 {
  color: var(--blue-hover);
}

.copilot-header h2 {
  font-size: 22px;
}

.copilot-header h3 {
  font-size: 18px;
}

.copilot-select {
  min-width: 110px;
  min-height: 40px;
  padding: 6px 8px;
  color: var(--ink);
  font: inherit;
  font-size: 16px;
  background: #fff;
  border: 1px solid var(--control-line);
  border-radius: 7px;
}

.copilot-select:focus-visible {
  outline: 2px solid var(--focus);
  outline-offset: 2px;
}

.copilot-form,
.copilot-card {
  display: grid;
  gap: 11px;
  min-width: 0;
}

.copilot-card {
  padding: clamp(10px, 3vw, 16px);
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--surface-subtle);
}

.copilot-fields,
.copilot-lock-field {
  min-width: 0;
  margin: 0;
  padding: 0;
  border: 0;
}

.copilot-fields {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(155px, 100%), 1fr));
  gap: 10px;
}

.copilot-fields legend {
  margin: 0 0 6px;
  color: var(--text);
  font-size: 15px;
  font-weight: 700;
}

.copilot-lock-field {
  grid-column: 1 / -1;
}

.copilot-locks,
.copilot-changes {
  display: grid;
  gap: 5px;
  list-style: none;
}

.copilot-locks label {
  display: flex;
  align-items: center;
  gap: 7px;
  min-height: 32px;
  color: var(--text);
  cursor: pointer;
}

.copilot-locks input {
  flex: none;
  width: 17px;
  height: 17px;
  accent-color: var(--blue-action);
}

.copilot-cost,
.copilot-change-type {
  color: var(--blue-hover);
  font-size: 14px;
  font-weight: 700;
}

.copilot-warnings {
  padding: 7px 12px 7px 24px;
  color: #63441f;
  font-size: 14px;
  line-height: 1.5;
  background: #fff8ed;
  border: 1px solid #ebdac3;
  border-radius: 7px;
}

.copilot-changes > li {
  padding: 8px;
  background: #fff;
  border: 1px solid var(--line);
  border-radius: 7px;
}

.copilot-before-after {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
  margin-top: 5px;
}

.copilot-before-after dt {
  margin-bottom: 2px;
  color: var(--muted);
  font-size: 13px;
}

.copilot-before-after dd {
  margin: 0;
}

@media (max-width: 380px) {
  .copilot-before-after {
    grid-template-columns: 1fr;
  }
}
</style>
