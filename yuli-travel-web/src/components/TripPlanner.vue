<template>
  <main class="trip-planner">
    <div class="trip-workspace">
      <aside class="trip-sidebar" aria-labelledby="my-trips">
        <h2 id="my-trips">我的旅行</h2>
        <button type="button" class="trip-button new-trip" :aria-pressed="!activeTrip"
          @click="selectDraft(null)">＋ 新建行程</button>
        <ul v-if="drafts.length" class="draft-list">
          <li v-for="draft in drafts" :key="draft.id">
            <button type="button" class="draft-button" :aria-pressed="activeId === draft.id"
              @click="selectDraft(draft.id)">
              <strong>{{ draft.trip.destination }}</strong>
              <span v-if="chatSources.get(draft.id)">问答原文</span>
              <span v-else>
                {{ draft.days.length }} 天 · {{ draft.trip.travelers }} 人
                <template v-if="planningStyles[draft.trip.planningStyle]"> · {{ planningStyles[draft.trip.planningStyle] }}</template>
              </span>
              <span v-if="draftOrdinals.has(draft.id)">
                第 {{ draftOrdinals.get(draft.id) }} 份<template v-if="completedIds.has(draft.id)"> · AI 补全版</template>
              </span>
            </button>
          </li>
        </ul>
        <p v-else class="trip-feedback">{{ loading ? '正在加载账号行程…' : '生成行程后，可以在这里继续编辑。' }}</p>
      </aside>

      <div class="trip-main" :inert="deleting.has(activeId) || applying.has(activeId)">
        <p v-if="listError" class="trip-error" role="alert">{{ listError }}
          <button type="button" class="trip-button small" @click="loadTrips">重新加载行程</button>
        </p>
        <p v-if="storageError" class="trip-error" role="alert">{{ storageError }}</p>
        <p v-if="activeFailure" class="trip-error" role="alert">{{ activeFailure.message }}
          <button v-if="activeFailure.status === 409 || activeFailure.status === 404" type="button" class="trip-button small"
            @click="reloadCurrentDraft">{{ dirty.has(activeId) ? '放弃未保存修改，载入服务器版本' : '载入服务器版本' }}</button>
          <button v-else type="button" class="trip-button small" @click="retryCurrentDraft">重试保存</button>
        </p>

        <template v-if="!activeTrip">
          <section class="trip-intro trip-intro-new">
            <div>
              <h1>规划一次旅行</h1>
              <p>告诉我想去哪里、和谁一起去。AI 会按天安排景点、活动和预计费用。</p>
            </div>
            <img src="../assets/brand-icon.png" alt="" width="128" height="128">
          </section>

          <TripComparison
            v-if="comparisonTrip"
            :trip="comparisonTrip"
            :draft-save-status="draftSaveStatus"
            allow-back
            @save="addDraft"
            @back="comparisonTrip = null"
          />
          <form v-else ref="tripFormElement" class="trip-form" @submit.prevent="generateTrip">
            <fieldset :disabled="generating" class="trip-form-fields">
              <legend>旅行需求</legend>
              <label class="trip-field wide">
                <span>目的地</span>
                <input v-model.trim="tripForm.destination" required maxlength="80" placeholder="例如：成都" />
              </label>
              <label class="trip-field">
                <span>旅行天数</span>
                <input v-model.number="tripForm.days" type="number" min="1" max="14" step="1" required />
              </label>
              <label class="trip-field">
                <span>出行人数</span>
                <input v-model.number="tripForm.travelers" type="number" min="1" max="30" step="1" required />
              </label>
              <label class="trip-field">
                <span>总预算（元）</span>
                <input v-model.number="tripForm.budget" type="number" min="0" :max="maxEstimatedCost" step="1"
                  placeholder="选填" />
              </label>
              <label class="trip-field wide">
                <span>旅行偏好</span>
                <textarea v-model.trim="tripForm.preferences" rows="3" maxlength="500"
                  placeholder="例如：尽量少走路，喜欢室内展览和当地小吃"></textarea>
              </label>
            </fieldset>
            <div class="trip-form-actions">
              <button type="submit" class="trip-button primary" :disabled="generating || !tripForm.destination.trim()">
                {{ generating ? '正在处理…' : generatedForForm ? '重试保存行程' : '生成行程' }}
              </button>
              <button type="button" class="trip-button" :disabled="generating || !tripForm.destination.trim()"
                @click="openComparison">对比方案</button>
              <p v-if="generating" class="trip-feedback" role="status">正在编排每天的活动，生成完成后会保存草稿。</p>
            </div>
            <p v-if="generationError" class="trip-error" role="alert">{{ generationError }}</p>
          </form>
        </template>

        <template v-else>
          <section class="trip-intro trip-overview" aria-labelledby="trip-title">
            <div class="trip-overview-header">
              <div>
                <h1 id="trip-title">{{ activeTrip.trip.destination }}</h1>
                <p v-if="activeSource">问答原文 · 已保存到账号</p>
                <p v-else>
                  {{ activeTrip.days.length }} 天 · {{ activeTrip.trip.travelers }} 人
                  <template v-if="planningStyles[activeTrip.trip.planningStyle]"> · {{ planningStyles[activeTrip.trip.planningStyle] }}</template>
                  <span> · {{ draftSaveStatus[activeId] === 'saved' ? '已保存到账号' : activeFailure ? '有修改尚未保存' : '保存中…' }}</span>
                </p>
              </div>
              <div class="trip-overview-actions">
                <button v-if="!activeSource" type="button" class="trip-button" @click="downloadCurrentTrip">下载 PDF</button>
                <button type="button" class="trip-button remove" @click="confirmDeleteId = activeId">删除行程</button>
              </div>
            </div>
            <div v-if="confirmDeleteId === activeId" class="trip-completion" role="group" aria-label="确认删除行程">
              <p>删除「{{ activeTrip.trip.destination }}」及其预算记录和出发清单？此操作无法撤销。</p>
              <div class="trip-overview-actions">
                <button type="button" class="trip-button remove" @click="deleteCurrentTrip">确认删除</button>
                <button type="button" class="trip-button" @click="confirmDeleteId = null">取消</button>
              </div>
            </div>
            <dl v-if="!activeSource" class="cost-overview">
              <div>
                <dt>总预算</dt>
                <dd>{{ activeTrip.trip.budget === null ? '未设置' : formatCost(activeTrip.trip.budget) }}</dd>
              </div>
              <div>
                <dt>活动已估算</dt>
                <dd>{{ formatCost(tripCosts.total) }}</dd>
              </div>
            </dl>
            <p v-if="!activeSource && tripCosts.unknown" class="trip-estimate-note">{{ tripCosts.unknown }} 项活动待估算</p>
            <p v-if="completedIds.has(activeTrip.id)" role="status">已保存 AI 补全版。费用为参考估算。</p>
            <div v-if="needsItineraryCompletion(activeTrip)" class="trip-completion">
              <p v-if="activeSource && currentCompletion?.saved" role="status">已根据这份问答原文生成可编辑的行程。</p>
              <p v-else-if="activeSource">AI 可以将这份原文整理为可编辑的每日安排，补充时间、地点和费用估算后另存为新行程。</p>
              <p v-else>AI 会参考现有安排补充时间、地点和费用估算，另存为新行程。账本和清单保留在原行程中。</p>
              <button v-if="currentCompletion?.saved" type="button" class="trip-button"
                @click="selectDraft(currentCompletion.copy.id)">查看补全版</button>
              <button v-else type="button" class="trip-button" :disabled="currentCompletion?.pending || draftSaveStatus[activeId] !== 'saved'"
                @click="completeCurrentTrip">{{ completionLabel }}</button>
            </div>
          </section>
          <p v-if="currentCompletion?.error" class="trip-error" role="alert">
            {{ currentCompletion.error }}<template v-if="activeSource"> 问答原文已保存在当前账号。</template>
          </p>
          <section v-if="activeSource" class="trip-form" aria-label="问答原文">
            <MarkdownReply :content="activeSource" />
          </section>
          <template v-else>
            <p v-if="pdfError" class="trip-error" role="alert">{{ pdfError }}</p>
            <nav class="trip-sections" aria-label="当前行程">
              <button
                v-for="(label, section) in tripSections"
                :key="section"
                type="button"
                class="trip-button"
                :aria-pressed="activeSection === section"
                @click="activeSection = section"
              >{{ label }}</button>
            </nav>
            <div v-show="activeSection === 'days'" class="trip-days">
              <TripDayEditor
                v-for="day in activeTrip.days"
                :key="`${activeTrip.id}:${day.dayNumber}`"
                :day="day"
                :busy="replan?.status === 'pending'"
                :replan="dayReplan(day.dayNumber)"
                @update="updateDay(activeTrip.id, $event)"
                @replan="replanDay(activeTrip, day, $event)"
              />
            </div>
            <TripBudget v-if="activeSection === 'budget'" :key="activeTrip.id" :draft="activeTrip" />
            <TripChecklist v-if="activeSection === 'checklist'" :key="activeTrip.id" :draft="activeTrip" />
            <TripRoute
              v-if="activeSection === 'route'"
              :key="`route:${activeTrip.id}`"
              :draft="activeTrip"
              :busy="replan?.status === 'pending'"
              :apply-change="applyDayChange"
            />
            <TripDisruption
              v-show="activeSection === 'disruption'"
              :key="`disruption:${activeTrip.id}`"
              :draft="activeTrip"
              :busy="replan?.status === 'pending'"
              :apply-change="applyDayChange"
            />
            <TripCopilot
              v-show="activeSection === 'copilot'"
              :key="`copilot:${activeTrip.id}`"
              :draft="activeTrip"
              :saved="draftSaveStatus[activeTrip.id] === 'saved'"
              :busy="replan?.status === 'pending'"
              :capture-source="captureCopilotSource"
              :apply-adjustment="applyCopilotAdjustment"
            />
            <TripComparison
              v-show="activeSection === 'comparison'"
              :key="`comparison:${activeTrip.id}`"
              :trip="activeTrip.trip"
              :draft-save-status="draftSaveStatus"
              @save="addDraft"
            />
          </template>
        </template>
      </div>
    </div>
  </main>
</template>

<script setup>
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import MarkdownReply from './MarkdownReply.vue'
import TripBudget from './TripBudget.vue'
import TripChecklist from './TripChecklist.vue'
import TripComparison from './TripComparison.vue'
import TripCopilot from './TripCopilot.vue'
import TripDayEditor from './TripDayEditor.vue'
import TripDisruption from './TripDisruption.vue'
import TripRoute from './TripRoute.vue'
import { useSessionRequest } from '../api-session.js'
import { downloadTripPdf } from '../trip-pdf.js'
import { completeSavedDraft, needsItineraryCompletion, readChatSource } from '../chat-itinerary.js'
import {
  createDraft, createReplannedDay, formatCost, maxEstimatedCost, planningStyles,
  requestItinerary, summarizeCosts, tripPath, validateTripRecord
} from '../trip-planner.js'

const props = defineProps({ active: { type: Boolean, default: true } })
const emit = defineEmits(['delete-draft'])
const request = useSessionRequest()
const drafts = ref([])
const versions = reactive(new Map())
const activeId = ref(null)
const deleting = reactive(new Set())
const removed = new Set()
const applying = reactive(new Set())
const creating = new Map()
const dirty = reactive(new Set())
const writes = reactive(new Map())
const failures = reactive(new Map())
const activeFailure = computed(() => failures.get(activeId.value))
const storageError = ref('')
const pdfError = ref('')
const confirmDeleteId = ref(null)
const listError = ref('')
const loading = ref(false)
let mounted = true
onBeforeUnmount(() => { mounted = false })

const activeTrip = computed(() => drafts.value.find(draft => draft.id === activeId.value))
const chatSources = computed(() => new Map(drafts.value.map(draft => [draft.id, readChatSource(draft)])))
const activeSource = computed(() => chatSources.value.get(activeId.value))
// 以原有创建时间区分同名行程，刷新后仍可在侧栏对应到同一份草稿。
const draftOrdinals = computed(() => {
  const groups = new Map()
  for (const draft of [...drafts.value].sort((left, right) => left.createdAt - right.createdAt || left.id.localeCompare(right.id))) {
    const group = groups.get(draft.trip.destination) ?? []
    group.push(draft.id)
    groups.set(draft.trip.destination, group)
  }
  const ordinals = new Map()
  for (const ids of groups.values()) {
    if (ids.length > 1) ids.forEach((id, index) => ordinals.set(id, index + 1))
  }
  return ordinals
})
const completions = reactive(new Map())
const completedIds = reactive(new Set())
const currentCompletion = computed(() => {
  const attempt = completions.get(activeId.value)
  if (attempt?.pending || (attempt && attempt.sourceVersion === versions.get(activeId.value)
    && attempt.source === JSON.stringify(activeTrip.value))) return attempt
  return null
})
const completionLabel = computed(() => {
  const attempt = currentCompletion.value
  if (attempt?.pending) return '正在补全…'
  if (attempt?.error) return attempt.copy ? '重试保存补全版' : '重试补全'
  return 'AI 补全行程'
})
let selectionRevision = 0
watch([activeId, () => props.active], () => { selectionRevision += 1 }, { flush: 'sync' })
const draftSaveStatus = computed(() => Object.fromEntries(drafts.value.map(({ id }) => [
  id, dirty.has(id) || writes.has(id) || applying.has(id) || failures.has(id) ? 'pending' : 'saved'
])))
const tripCosts = computed(() => summarizeCosts(activeTrip.value?.days.flatMap(day => day.activities) ?? []))
const tripSections = {
  days: '行程安排',
  route: '路线检查',
  disruption: '应急调整',
  copilot: '对话调整',
  budget: '预算账本',
  checklist: '出发清单',
  comparison: '对比方案'
}
const activeSection = ref('days')
const comparisonTrip = ref(null)
const emptyTrip = { destination: '', days: 3, travelers: 2, budget: '', preferences: '' }
const tripForm = reactive({ ...emptyTrip })
const tripFormElement = ref(null)
const generating = ref(false)
const generationError = ref('')
const generatedDraft = ref(null)
const generatedForForm = computed(() => generatedDraft.value && JSON.stringify(generatedDraft.value.trip) === JSON.stringify(tripRequest()))
const replan = ref(null)

function currentDraft(id) {
  return drafts.value.find(draft => draft.id === id)
}

function remember(record) {
  const { draft, version } = validateTripRecord(record)
  if (!mounted || removed.has(draft.id) || deleting.has(draft.id)) return
  const index = drafts.value.findIndex(item => item.id === draft.id)
  if (index < 0) drafts.value.push(draft)
  else drafts.value[index] = draft
  versions.set(draft.id, version)
}

async function loadTrips() {
  if (loading.value) return
  loading.value = true
  listError.value = ''
  try {
    const records = await request('/trips')
    if (!Array.isArray(records)) throw new Error('无法读取账号行程，请重试。')
    // 初始列表与聊天保存可能同时返回，保留已写入或正在编辑的行程。
    for (const record of records) {
      validateTripRecord(record)
      if (!versions.has(record.draft.id)) remember(record)
    }
    drafts.value.sort((a, b) => b.createdAt - a.createdAt)
  } catch (error) {
    listError.value = error.message || '加载账号行程失败。'
  } finally {
    loading.value = false
  }
}
loadTrips()

async function selectDraft(id) {
  const revision = ++selectionRevision
  storageError.value = ''
  confirmDeleteId.value = null
  if (id !== null && !currentDraft(id)) {
    try {
      const record = await request(tripPath(id))
      if (selectionRevision !== revision || !mounted) return
      remember(record)
      if (!currentDraft(id)) throw new Error('这份行程已删除。')
    } catch (error) {
      if (selectionRevision === revision) storageError.value = error.status === 404 ? '这份行程已删除或不可用。' : error.message
      return
    }
  }
  if (activeId.value !== id) activeSection.value = 'days'
  pdfError.value = ''
  comparisonTrip.value = null
  activeId.value = id
  window.scrollTo(0, 0)
}

function forgetDraft(id) {
  removed.add(id)
  drafts.value = drafts.value.filter(draft => draft.id !== id)
  versions.delete(id)
  dirty.delete(id)
  failures.delete(id)
  completions.delete(id)
  completedIds.delete(id)
  for (const [sourceId, attempt] of completions) {
    if (attempt.copy?.id === id) completions.delete(sourceId)
  }
  if (replan.value?.tripId === id) replan.value = null
  if (activeId.value === id) selectDraft(null)
  emit('delete-draft', id)
}

async function deleteCurrentTrip() {
  const id = activeId.value
  if (!id || confirmDeleteId.value !== id || deleting.has(id)) return
  deleting.add(id)
  storageError.value = ''
  try {
    await request(tripPath(id), { method: 'DELETE' })
    forgetDraft(id)
  } catch (error) {
    if (error.status === 404) forgetDraft(id)
    else storageError.value = error.message || '删除失败，请重试。'
  } finally {
    deleting.delete(id)
    if (dirty.has(id) && !failures.has(id)) flushEdits(id).catch(() => {})
  }
}

function tripRequest() {
  return { ...tripForm, budget: tripForm.budget === '' ? null : tripForm.budget }
}

function openComparison() {
  if (generating.value || !tripFormElement.value?.reportValidity()) return
  comparisonTrip.value = tripRequest()
}

async function generateTrip() {
  if (generating.value || !tripForm.destination.trim()) return

  generating.value = true
  generationError.value = ''
  const trip = tripRequest()
  try {
    if (!generatedForForm.value) {
      const itinerary = await requestItinerary(request, '', trip)
      generatedDraft.value = createDraft(trip, itinerary)
    }
    const draft = generatedDraft.value
    await saveChatDraft(draft)
    if (activeId.value === null) selectDraft(draft.id)
    generatedDraft.value = null
    Object.assign(tripForm, emptyTrip)
  } catch (error) {
    generationError.value = error.message || '生成行程失败，请重试。'
  } finally {
    generating.value = false
  }
}

async function addDraft(draft) {
  try {
    await saveChatDraft(draft)
    storageError.value = ''
  } catch (error) {
    storageError.value = error.message || '保存行程失败，请重试。'
  }
}

/** POST 使用稳定的草稿 ID。响应丢失后重试只接受当前账号下内容相同的记录。 */
async function saveChatDraft(draft, source) {
  if (!mounted || removed.has(draft.id) || deleting.has(draft.id)) throw new Error('这份行程已失效，请重新生成。')
  if (currentDraft(draft.id)) return
  if (creating.has(draft.id)) return creating.get(draft.id)
  async function create() {
    let record
    try {
      record = await request('/trips', { method: 'POST', body: source ? { draft, ...source } : { draft } })
    } catch (error) {
      if (error.status !== 409) throw error
      if (source) {
        const latest = await request(tripPath(source.sourceId))
        if (latest.version !== source.sourceVersion) throw error
      }
      try {
        record = await request(tripPath(draft.id))
      } catch (lookupError) {
        if (lookupError.status === 404) throw error
        throw lookupError
      }
      const sortKeys = (_, value) => value && typeof value === 'object' && !Array.isArray(value)
        ? Object.fromEntries(Object.entries(value).sort(([a], [b]) => a.localeCompare(b))) : value
      if (JSON.stringify(record.draft, sortKeys) !== JSON.stringify(draft, sortKeys)) throw error
    }
    remember(record)
    drafts.value.sort((a, b) => b.createdAt - a.createdAt)
  }
  const saving = create()
  creating.set(draft.id, saving)
  try {
    await saving
  } finally {
    creating.delete(draft.id)
  }
}

defineExpose({ saveChatDraft, selectDraft })

async function completeCurrentTrip() {
  const original = activeTrip.value
  if (!original || !needsItineraryCompletion(original) || currentCompletion.value?.pending || currentCompletion.value?.saved) return
  if (draftSaveStatus.value[original.id] !== 'saved') return
  const source = JSON.stringify(original)
  const revision = selectionRevision
  const sourceVersion = versions.get(original.id)
  const attempt = reactive({ source, sourceVersion, copy: currentCompletion.value?.copy, pending: true, saved: false, error: '' })
  completions.set(original.id, attempt)
  try {
    if (!attempt.copy) attempt.copy = await completeSavedDraft(request, JSON.parse(source))
    const latest = await request(tripPath(original.id))
    if (!mounted || deleting.has(original.id) || removed.has(original.id)) return
    if (latest.version !== sourceVersion) {
      throw Object.assign(new Error('原行程已更新，请按最新版本重新补全。'), { status: 409 })
    }
    if (versions.get(original.id) !== sourceVersion || draftSaveStatus.value[original.id] !== 'saved'
      || JSON.stringify(currentDraft(original.id)) !== source) throw new Error('原行程已有修改，请按当前内容重新补全。')
    await saveChatDraft(attempt.copy, { sourceId: original.id, sourceVersion })
    attempt.saved = true
    completedIds.add(attempt.copy.id)
    if (props.active && selectionRevision === revision && activeId.value === original.id
      && JSON.stringify(activeTrip.value) === source && versions.get(original.id) === sourceVersion) selectDraft(attempt.copy.id)
  } catch (error) {
    if (error.status === 409 && versions.get(original.id) === sourceVersion) {
      attempt.copy = null
      failures.set(original.id, Object.assign(new Error('原行程发生版本冲突，请载入服务器版本后重新补全。'), { status: 409 }))
    } else if (error.status === 404) {
      forgetDraft(original.id)
      storageError.value = '原行程已删除或不可用，无法保存补全版。'
    } else {
      attempt.error = error.message || '补全行程失败，请重试。'
      if (activeId.value === original.id && (versions.get(original.id) !== sourceVersion
        || JSON.stringify(activeTrip.value) !== source)) storageError.value = '原行程已有修改，请按当前内容重新补全。'
    }
  } finally {
    attempt.pending = false
  }
}

/** 同一行程串行保存。等待响应期间发生的新输入合并到下一次提交。 */
function flushEdits(id) {
  if (writes.has(id)) return writes.get(id)
  async function drain() {
    while (mounted && dirty.has(id) && !deleting.has(id) && !removed.has(id)) {
      dirty.delete(id)
      try {
        const record = validateTripRecord(await request(tripPath(id), {
          method: 'PUT', body: { draft: JSON.parse(JSON.stringify(currentDraft(id))), version: versions.get(id) }
        }))
        if (!removed.has(id)) versions.set(id, record.version)
        failures.delete(id)
      } catch (error) {
        if (!removed.has(id)) {
          dirty.add(id)
          failures.set(id, error)
        }
        throw error
      }
    }
  }
  const pending = drain().finally(() => writes.delete(id))
  writes.set(id, pending)
  return pending
}

function retryCurrentDraft() {
  flushEdits(activeId.value).catch(() => {})
}

async function reloadCurrentDraft() {
  const id = activeId.value
  if (!id || applying.has(id)) return
  applying.add(id)
  try {
    remember(await request(tripPath(id)))
    dirty.delete(id)
    failures.delete(id)
  } catch (error) {
    if (error.status === 404) forgetDraft(id)
    else storageError.value = error.message
  } finally {
    applying.delete(id)
  }
}

function updateDay(id, updatedDay) {
  const draft = currentDraft(id)
  if (!draft || deleting.has(id) || applying.has(id)) return
  const index = draft.days.findIndex(day => day.dayNumber === updatedDay.dayNumber)
  if (index < 0) return
  draft.days[index] = updatedDay
  dirty.add(id)
  if (!failures.has(id)) flushEdits(id).catch(() => {})
}

function dayReplan(dayNumber) {
  if (replan.value?.tripId === activeId.value && replan.value.dayNumber === dayNumber) return replan.value
  return null
}

async function saveReplacement(id, originalDay, replacementDay) {
  const draft = currentDraft(id)
  const index = draft?.days.indexOf(originalDay) ?? -1
  if (index < 0 || replacementDay.dayNumber !== originalDay.dayNumber) throw new Error('当天行程已有改动，请重新生成预览。')
  if (deleting.has(id) || applying.has(id) || draftSaveStatus.value[id] !== 'saved') {
    throw new Error('行程正在保存或已有未保存的修改，请稍后再试。')
  }
  applying.add(id)
  try {
    const days = [...draft.days]
    days[index] = replacementDay
    const record = validateTripRecord(await request(tripPath(id), {
      method: 'PUT', body: { draft: { ...draft, days }, version: versions.get(id) }
    }))
    if (!mounted || removed.has(id) || deleting.has(id)) throw new Error('行程已不可用。')
    draft.days[index] = record.draft.days[index]
    versions.set(id, record.version)
  } catch (error) {
    if (error.status === 409 || error.status === 404) failures.set(id, error)
    throw error
  } finally {
    applying.delete(id)
  }
}

function applyDayChange(id, originalDay, replacementDay) {
  if (replan.value?.status === 'pending') throw new Error('请等待单日重排结束。')
  return saveReplacement(id, originalDay, replacementDay)
}

function captureCopilotSource(id, originalDay) {
  const draft = activeTrip.value
  if (draft?.id !== id || !draft.days.includes(originalDay) || deleting.has(id)) throw new Error('行程已有改动，请重新解析调整条件。')
  if (replan.value?.status === 'pending' || draftSaveStatus.value[id] !== 'saved') throw new Error('请等待行程保存或重排完成。')
  return { id, dayNumber: originalDay.dayNumber, revision: versions.get(id) }
}

function applyCopilotAdjustment(source, originalDay, replacementDay) {
  const latest = captureCopilotSource(source.id, originalDay)
  if (latest.revision !== source.revision || latest.dayNumber !== source.dayNumber) throw new Error('行程已更新，请重新生成调整预览。')
  return saveReplacement(source.id, originalDay, replacementDay)
}

async function replanDay(draft, day, instructions) {
  if (replan.value?.status === 'pending') return
  const target = { tripId: draft.id, dayNumber: day.dayNumber }
  if (day.activities.some(activity => !activity.title.trim() || !activity.time)) {
    replan.value = { ...target, status: 'error', message: '请填写当天每项活动的名称和时间后再试。' }
    return
  }

  replan.value = { ...target, status: 'pending' }
  const activities = day.activities.map(({ time, title, location, notes, estimatedCost, costCategory, coordinates }) => ({
    time, title, location, notes, estimatedCost, costCategory, coordinates
  }))
  try {
    const updatedDay = await requestItinerary(request, '/replan-day', {
      trip: draft.trip,
      day: { dayNumber: day.dayNumber, title: day.title.trim() || `第 ${day.dayNumber} 天`, activities },
      instructions
    })
    await saveReplacement(draft.id, day, createReplannedDay(updatedDay, day.dayNumber))
    replan.value = { ...target, status: 'success' }
  } catch (error) {
    if (!removed.has(draft.id)) replan.value = { ...target, status: 'error', message: error.message || '重排行程失败，请重试。' }
  }
}

function downloadCurrentTrip() {
  pdfError.value = ''
  try {
    downloadTripPdf(activeTrip.value)
  } catch {
    pdfError.value = '无法生成 PDF，请重试。'
  }
}
</script>

<style>
.trip-planner {
  min-height: calc(100dvh - var(--app-header-height, 0px));
  background: radial-gradient(ellipse at top right, #e7ecff, transparent 56%), var(--page);
}

.trip-planner .trip-button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 40px;
  padding: 8px 14px;
  color: var(--blue-hover);
  font: inherit;
  font-size: 14px;
  font-weight: 700;
  background: var(--surface);
  border: 1px solid var(--control-line);
  border-radius: 10px;
  cursor: pointer;
}

.trip-planner .trip-button:hover:not(:disabled) {
  background: var(--surface-accent);
}

.trip-planner .trip-button.primary {
  min-height: 44px;
  padding-inline: 18px;
  color: #fff;
  background: var(--blue-action);
  border-color: var(--blue-action);
}

.trip-planner .trip-button.primary:hover:not(:disabled) {
  background: var(--blue-hover);
}

.trip-planner .trip-button.small {
  min-height: 36px;
  padding: 4px 10px;
  font-size: 13px;
}

.trip-planner .trip-button.remove {
  color: #882f2a;
}

.trip-planner .trip-button:disabled {
  cursor: not-allowed;
  opacity: 0.5;
}

.trip-planner .trip-field {
  display: grid;
  min-width: 0;
  gap: 6px;
  color: var(--text);
  font-size: 14px;
  font-weight: 650;
}

.trip-planner .trip-field input,
.trip-planner .trip-field textarea {
  width: 100%;
  min-width: 0;
  min-height: 40px;
  padding: 9px 10px;
  color: var(--ink);
  font: inherit;
  font-size: 16px;
  font-weight: 400;
  background: #fff;
  border: 1px solid var(--control-line);
  border-radius: 9px;
}

.trip-planner .trip-field textarea {
  resize: vertical;
}

.trip-planner .trip-feedback,
.trip-planner .trip-error {
  font-size: 14px;
  line-height: 1.55;
}

.trip-planner .trip-feedback {
  color: var(--muted);
}

.trip-planner .trip-error {
  padding: 8px 12px;
  color: #842c25;
  background: #fff1ed;
  border-radius: 8px;
}
</style>

<style scoped>
.trip-workspace {
  display: grid;
  grid-template-columns: 238px minmax(0, 1fr);
  align-items: start;
  gap: 24px;
  width: min(var(--workspace-width), 100%);
  padding: clamp(18px, 3vw, 36px) var(--page-gutter) 40px;
  margin-inline: auto;
}

.trip-sidebar {
  display: grid;
  gap: 14px;
  min-width: 0;
  padding: 18px;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: 18px;
  box-shadow: var(--card-shadow);
}

.trip-sidebar h2 {
  font-size: 17px;
}

.trip-planner .new-trip {
  color: var(--blue-hover);
  background: var(--surface-accent);
  border-color: transparent;
}

.trip-planner .new-trip:hover,
.trip-planner .new-trip[aria-pressed="true"] {
  border-color: #a4b7ee;
}

.draft-list,
.trip-main,
.trip-days {
  display: grid;
  min-width: 0;
}

.draft-list {
  gap: 6px;
  list-style: none;
}

.draft-button {
  display: grid;
  gap: 4px;
  width: 100%;
  padding: 9px 10px;
  color: var(--ink);
  font: inherit;
  font-size: 14px;
  text-align: left;
  background: var(--surface-subtle);
  border: 1px solid transparent;
  border-radius: 8px;
  cursor: pointer;
  overflow-wrap: anywhere;
}

.draft-button:hover,
.draft-button[aria-pressed="true"] {
  color: var(--blue-hover);
  background: var(--surface-accent);
  border-color: #a4b7ee;
}

.draft-button span {
  color: var(--muted);
  font-size: 13px;
}

.trip-main,
.trip-days {
  gap: 20px;
}

.trip-intro {
  position: relative;
  isolation: isolate;
  min-width: 0;
  padding: clamp(20px, 4vw, 34px);
  color: #fff;
  background:
    radial-gradient(ellipse at 100% 20%, #5143aa8c, transparent 65%),
    linear-gradient(115deg, var(--night), var(--night-blue));
  border-radius: 20px;
  overflow-wrap: anywhere;
  box-shadow: var(--card-shadow);
}

.trip-intro-new {
  display: grid;
  grid-template-columns: minmax(0, 1fr) clamp(70px, 14vw, 138px);
  align-items: center;
  gap: clamp(8px, 4vw, 36px);
}

.trip-intro-new::before {
  position: absolute;
  z-index: -1;
  inset: 0;
  background: repeating-radial-gradient(circle at 89% 53%, transparent 0 26px, #85dff031 27px 28px, transparent 29px 42px);
  border-radius: inherit;
  mask-image: linear-gradient(to left, #000, transparent 62%);
  content: "";
}

.trip-intro-new img {
  display: block;
  width: 100%;
  height: auto;
}

.trip-intro h1 {
  font-size: clamp(28px, 5vw, 42px);
  line-height: 1.2;
}

.trip-intro p {
  margin-top: 9px;
  color: #e1ebff;
  line-height: 1.6;
}

.trip-intro button:focus-visible {
  outline-color: var(--gold);
}

.trip-form {
  display: grid;
  gap: 18px;
  padding: clamp(16px, 4vw, 28px);
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: 20px;
  box-shadow: var(--card-shadow);
}

.trip-form-fields {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
  min-width: 0;
  border: 0;
}

.trip-form-fields legend {
  margin-bottom: 14px;
  color: var(--ink);
  font-size: 18px;
  font-weight: 750;
}

.trip-form-fields .wide {
  grid-column: 1 / -1;
}

.trip-form-actions,
.trip-overview-actions,
.trip-sections,
.trip-overview-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
}

.trip-sections {
  gap: 8px;
  padding: 8px;
  border: 1px solid var(--line);
  border-radius: 14px;
  background: var(--surface);
}

.trip-sections .trip-button {
  border-color: transparent;
}

.trip-sections .trip-button[aria-pressed="true"] {
  color: #fff;
  background: var(--blue-action);
  border-color: var(--blue-action);
}

.trip-overview-header {
  justify-content: space-between;
}

.cost-overview {
  display: flex;
  flex-wrap: wrap;
  gap: 10px 28px;
  margin-top: 18px;
  padding-top: 14px;
  border-top: 1px solid #ffffff38;
}

.cost-overview dt {
  color: #d4e2ff;
  font-size: 14px;
}

.cost-overview dd {
  margin: 3px 0 0;
  font-size: 20px;
  font-weight: 750;
}

.trip-estimate-note {
  font-size: 14px;
}

.trip-completion {
  display: grid;
  justify-items: start;
  gap: 10px;
  margin-top: 16px;
  padding-top: 12px;
  border-top: 1px solid #ffffff38;
}

.trip-completion p {
  margin-top: 0;
  font-size: 14px;
}

@media (max-width: 720px) {
  .trip-workspace {
    grid-template-columns: minmax(0, 1fr);
    gap: 14px;
  }

  .draft-list {
    grid-template-columns: repeat(auto-fit, minmax(120px, 1fr));
  }

  .trip-form-fields {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 470px) {
  .trip-sections {
    display: grid;
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 4px;
  }

  .trip-sections .trip-button {
    padding-inline: 4px;
  }
}

</style>
