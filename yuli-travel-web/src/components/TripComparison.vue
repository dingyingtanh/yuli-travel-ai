<template>
  <section class="trip-comparison" aria-labelledby="comparison-title">
    <div class="comparison-header">
      <div>
        <h2 id="comparison-title">对比行程方案</h2>
        <p class="trip-feedback">
          {{ trip.destination }} · {{ trip.days }} 天 · {{ trip.travelers }} 人
          <span v-if="trip.budget !== null"> · 预算 {{ formatCost(trip.budget) }}</span>
        </p>
      </div>
      <button v-if="allowBack" type="button" class="trip-button" @click="$emit('back')">返回修改需求</button>
    </div>

    <form class="comparison-form" @submit.prevent="generateComparison">
      <fieldset :disabled="running">
        <legend>选择至少两种方案</legend>
        <div class="comparison-options">
          <label v-for="(label, style) in planningStyles" :key="style">
            <input v-model="selected" type="checkbox" :value="style" />
            {{ label }}
          </label>
        </div>
      </fieldset>
      <button type="submit" class="trip-button primary" :disabled="!canGenerate">
        {{ running ? '正在生成方案…' : '生成对比' }}
      </button>
    </form>
    <p v-if="running" class="trip-feedback" role="status">正在生成所选方案，准备好的方案会先显示。</p>

    <div v-if="visibleResults.length" class="comparison-results">
      <p v-if="readyCount > 1" id="comparison-hint" class="trip-feedback">
        「独有地点」按当前已生成方案中的地点名称比较。窄屏可横向滚动查看。
      </p>
      <div
        class="comparison-scroll"
        tabindex="0"
        role="region"
        aria-label="各方案费用和每日活动"
        :aria-describedby="readyCount > 1 ? 'comparison-hint' : undefined"
      >
        <table class="comparison-table" :style="{ minWidth: `${84 + 204 * visibleResults.length}px` }">
          <thead>
            <tr>
              <th scope="col">对比项</th>
              <th v-for="{ style } in visibleResults" :key="style" scope="col">{{ planningStyles[style] }}</th>
            </tr>
          </thead>
          <tbody>
            <tr>
              <th scope="row">活动已估算</th>
              <td v-for="result in visibleResults" :key="result.style">
                <template v-if="result.draft">
                  <strong class="comparison-cost">{{ formatCost(result.cost.total) }}</strong>
                  <p v-if="result.cost.unknown" class="trip-feedback">{{ result.cost.unknown }} 项待估算</p>
                </template>
                <template v-else-if="result.status === 'error'">
                  <p class="trip-error" role="alert">{{ result.message }}</p>
                  <button type="button" class="trip-button small" :disabled="running"
                    :aria-label="`重试${planningStyles[result.style]}`" @click="generateStyle(result.style)">重试</button>
                </template>
                <span v-else class="trip-feedback">生成中…</span>
              </td>
            </tr>
            <tr>
              <th scope="row">保存</th>
              <td v-for="result in visibleResults" :key="result.style">
                <template v-if="result.draft">
                  <button v-if="draftSaveStatus[result.draft.id] === 'pending'" type="button" class="trip-button small"
                    :aria-label="`重试保存${planningStyles[result.style]}`" @click="$emit('save', result.draft)">
                    重试保存
                  </button>
                  <button v-else type="button" class="trip-button small"
                    :disabled="draftSaveStatus[result.draft.id] === 'saved'"
                    :aria-label="`保存${planningStyles[result.style]}`" @click="$emit('save', result.draft)">
                    {{ draftSaveStatus[result.draft.id] === 'saved' ? '已保存到账号' : '保存行程' }}
                  </button>
                </template>
                <span v-else aria-hidden="true">—</span>
              </td>
            </tr>
            <tr v-for="dayNumber in trip.days" :key="dayNumber">
              <th scope="row">第 {{ dayNumber }} 天</th>
              <td v-for="result in visibleResults" :key="result.style">
                <template v-if="result.draft">
                  <p class="comparison-day-title">{{ result.draft.days[dayNumber - 1].title }}</p>
                  <ol class="comparison-activities">
                    <li v-for="activity in result.draft.days[dayNumber - 1].activities" :key="activity.id">
                      <span class="comparison-time">{{ activity.time }}</span>
                      <span>{{ activity.title }}</span>
                      <p v-if="activity.location && activity.location !== activity.title" class="trip-feedback">
                        {{ activity.location }}
                      </p>
                      <span v-if="readyCount > 1 && locationCounts.get(placeKey(activity)) === 1"
                        class="unique-place">独有地点</span>
                    </li>
                  </ol>
                </template>
                <span v-else aria-hidden="true">—</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>
  </section>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { createDraft, formatCost, planningStyles, requestItinerary, summarizeCosts } from '../trip-planner.js'
import { useSessionRequest } from '../api-session.js'

const request = useSessionRequest()

const props = defineProps({
  trip: { type: Object, required: true },
  draftSaveStatus: { type: Object, required: true },
  allowBack: Boolean
})
defineEmits(['save', 'back'])

const selected = ref(['budget', 'relaxed'])
const results = reactive({})
const running = computed(() => Object.values(results).some(result => result.status === 'pending'))
const visibleResults = computed(() => Object.keys(planningStyles)
  .filter(style => selected.value.includes(style) && results[style])
  .map(style => results[style]))
const readyCount = computed(() => visibleResults.value.filter(result => result.draft).length)
const canGenerate = computed(() => selected.value.length >= 2 && !running.value
  && selected.value.some(style => results[style]?.status !== 'ready'))

const locationCounts = computed(() => {
  const counts = new Map()
  for (const { draft } of visibleResults.value) {
    if (!draft) continue
    const places = new Set(draft.days.flatMap(day => day.activities.map(placeKey)).filter(Boolean))
    for (const place of places) counts.set(place, (counts.get(place) ?? 0) + 1)
  }
  return counts
})

function placeKey(activity) {
  return activity.location.trim().normalize('NFKC').toLowerCase()
}

function generateComparison() {
  if (!canGenerate.value) return
  return Promise.all(selected.value.filter(style => results[style]?.status !== 'ready').map(generateStyle))
}

async function generateStyle(style) {
  if (results[style]?.status === 'pending') return
  results[style] = { style, status: 'pending' }
  const trip = { ...props.trip, planningStyle: style }
  try {
    const itinerary = await requestItinerary(request, '', trip)
    const draft = createDraft(trip, itinerary)
    const cost = summarizeCosts(draft.days.flatMap(day => day.activities))
    results[style] = { style, status: 'ready', draft, cost }
  } catch (error) {
    results[style] = { style, status: 'error', message: error.message || '生成方案失败，请重试。' }
  }
}
</script>

<style scoped>
.trip-comparison {
  display: grid;
  gap: 16px;
  min-width: 0;
  padding: clamp(14px, 3vw, 24px);
  background: #fff;
  border: 1px solid var(--line);
  border-radius: 16px;
}

.comparison-header,
.comparison-form,
.comparison-options {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px 14px;
}

.comparison-header,
.comparison-form {
  justify-content: space-between;
}

.comparison-header h2 {
  margin-bottom: 4px;
  color: var(--blue-hover);
  font-size: 21px;
}

.comparison-header p {
  overflow-wrap: anywhere;
}

.comparison-form {
  align-items: flex-end;
  padding: 12px;
  background: var(--surface-subtle);
  border-radius: 10px;
}

.comparison-form fieldset {
  min-width: 0;
  border: 0;
}

.comparison-form legend {
  margin-bottom: 8px;
  color: var(--text);
  font-size: 14px;
  font-weight: 700;
}

.comparison-options label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 32px;
  color: var(--text);
  font-size: 14px;
  cursor: pointer;
}

.comparison-options input {
  width: 16px;
  height: 16px;
  accent-color: var(--blue-action);
}

.comparison-results,
.comparison-scroll {
  min-width: 0;
}

.comparison-scroll {
  margin-top: 8px;
  overflow-x: auto;
  border: 1px solid var(--line);
  border-radius: 10px;
}

.comparison-scroll:focus-visible {
  outline: 2px solid var(--focus);
  outline-offset: 2px;
}

.comparison-table {
  width: 100%;
  table-layout: fixed;
  border-collapse: collapse;
  color: var(--text);
  font-size: 14px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.comparison-table th,
.comparison-table td {
  padding: 12px;
  border-bottom: 1px solid var(--line);
  text-align: left;
  vertical-align: top;
}

.comparison-table th:first-child {
  width: 84px;
}

.comparison-table th {
  color: var(--blue-hover);
  background: var(--surface-subtle);
}

.comparison-table tr:last-child :is(th, td) {
  border-bottom: 0;
}

.comparison-table td + td {
  border-left: 1px solid var(--line);
}

.comparison-table .trip-error {
  margin-bottom: 6px;
}

.comparison-cost {
  color: var(--blue-hover);
  font-size: 18px;
}

.comparison-day-title {
  margin-bottom: 8px;
  font-weight: 750;
}

.comparison-activities {
  display: grid;
  gap: 8px;
  list-style: none;
}

.comparison-time {
  margin-inline-end: 6px;
  color: var(--muted);
  font-variant-numeric: tabular-nums;
}

.unique-place {
  display: inline-block;
  margin-top: 2px;
  padding: 1px 5px;
  color: var(--blue-hover);
  background: var(--surface-accent);
  border-radius: 4px;
  font-size: 12px;
}
</style>
