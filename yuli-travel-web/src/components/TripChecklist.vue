<template>
  <section class="checklist-panel" aria-labelledby="trip-checklist-title">
    <header class="checklist-header">
      <h2 id="trip-checklist-title">出发清单</h2>
      <p class="trip-feedback" role="status">已完成 {{ completedCount }} / {{ taskCount }} 项</p>
    </header>

    <progress class="checklist-progress" :value="completedCount" :max="taskCount" aria-label="出发清单完成度"></progress>
    <p v-if="stored.loadError.value" class="trip-error" role="alert">{{ stored.loadError.value }}
      <button type="button" class="trip-button small" @click="stored.load">重新载入清单</button>
    </p>
    <p v-else-if="stored.unreadable.value" class="trip-error" role="status">部分清单记录格式有误。</p>
    <p v-if="stored.pending.value" class="trip-feedback" role="status">正在同步清单…</p>

    <div class="checklist-groups">
      <section v-for="group in checklist" :key="group.id" class="checklist-group"
        :aria-labelledby="`trip-checklist-${group.id}`">
        <h3 :id="`trip-checklist-${group.id}`">{{ group.label }}</h3>
        <ul>
          <li v-for="task in group.tasks" :key="task.id" class="checklist-item">
            <label class="checklist-task">
              <input :disabled="locked" type="checkbox" :checked="task.completed" @change="changeTask(task, $event.target)" />
              <span>{{ task.title }}</span>
            </label>
            <button :disabled="locked" v-if="task.custom" type="button" class="trip-button small remove"
              :aria-label="`移除清单事项 ${task.title}`" @click="removeTask(task.id)">移除</button>
          </li>
        </ul>
      </section>
    </div>

    <form class="checklist-form" @submit.prevent="addTask">
      <label class="trip-field">
        <span>清单事项</span>
        <input :disabled="locked" v-model.trim="form.title" placeholder="例如：带上便携充电宝" required maxlength="100" />
      </label>
      <label class="trip-field">
        <span>清单类别</span>
        <select :disabled="locked" v-model="form.group" class="checklist-select">
          <option v-for="group in groups" :key="group.id" :value="group.id">{{ group.label }}</option>
        </select>
      </label>
      <button :disabled="locked" type="submit" class="trip-button primary">添加事项</button>
    </form>
    <p v-if="error" class="trip-error" role="alert">{{ error }}</p>
  </section>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { createLocalId } from '../trip-planner.js'
import { useSessionRequest } from '../api-session.js'
import { usePreparationItems } from '../trip-preparations.js'

const props = defineProps({ draft: { type: Object, required: true } })
const checklistKind = 'checklist'
const groups = [
  {
    id: 'tickets', label: '订票', defaults: [
      { id: 'round-trip', title: '确认往返车票或机票' },
      { id: 'local-transport', title: '查好当地交通和接驳方式' }
    ]
  },
  {
    id: 'reservations', label: '预约', defaults: [
      { id: 'lodging', title: '确认住宿订单' },
      { id: 'attractions', title: '核对景点和餐厅预约' }
    ]
  },
  {
    id: 'packing', label: '行李', defaults: [
      { id: 'documents', title: '备好出行证件和必要票据' },
      { id: 'supplies', title: '整理衣物、洗漱用品和充电器' }
    ]
  }
]

function isCustomTask(value) {
  return typeof value?.title === 'string' && value.title.trim().length > 0 && value.title.length <= 100
    && groups.some(group => group.id === value.group)
    && typeof value.completed === 'boolean' && Number.isFinite(value.createdAt)
}

const stored = usePreparationItems(useSessionRequest(), props.draft.id, checklistKind, value => typeof value === 'boolean' || isCustomTask(value))
const locked = computed(() => stored.pending.value || Boolean(stored.loadError.value))
const records = stored.items
const form = reactive({ title: '', group: 'packing' })
const error = ref('')
let newTaskId
const checklist = computed(() => {
  const customTasks = [...records]
    .filter(([, item]) => typeof item === 'object')
    .map(([id, item]) => ({ ...item, id, custom: true }))
    .sort((left, right) => left.createdAt - right.createdAt)
  return groups.map(({ id, label, defaults }) => ({
    id,
    label,
    tasks: [
      ...defaults.map(task => ({ ...task, completed: records.get(task.id) === true })),
      ...customTasks.filter(task => task.group === id)
    ]
  }))
})
const allTasks = computed(() => checklist.value.flatMap(group => group.tasks))
const taskCount = computed(() => allTasks.value.length)
const completedCount = computed(() => allTasks.value.filter(task => task.completed).length)

async function storeTask(id, value) {
  await stored.save(id, value)
  error.value = ''
}

async function changeTask(task, checkbox) {
  const completed = checkbox.checked
  const { title, group, createdAt } = task
  try {
    await storeTask(task.id, task.custom ? { title, group, completed, createdAt } : completed)
  } catch {
    checkbox.checked = task.completed
    error.value = '无法保存清单进度，请重试。'
  }
}

async function addTask() {
  if (locked.value) return
  const task = { ...form, completed: false, createdAt: Date.now() }
  if (!isCustomTask(task)) {
    error.value = '请填写清单事项并选择类别。'
    return
  }
  try {
    newTaskId ??= createLocalId()
    await storeTask(newTaskId, task)
    newTaskId = null
    form.title = ''
  } catch {
    error.value = '无法添加清单事项，请重试。'
  }
}

async function removeTask(id) {
  try {
    await stored.remove(id)
    error.value = ''
  } catch {
    error.value = '无法移除清单事项，请重试。'
  }
}
</script>

<style scoped>
.checklist-panel {
  display: grid;
  gap: 15px;
  min-width: 0;
  padding: clamp(14px, 3vw, 24px);
  background: #fff;
  border: 1px solid var(--line);
  border-radius: 16px;
  overflow-wrap: anywhere;
}

.checklist-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 7px 14px;
}

.checklist-panel h2,
.checklist-panel h3 {
  color: var(--blue-hover);
}

.checklist-panel h2 {
  font-size: 22px;
}

.checklist-panel h3 {
  margin: 0 0 7px;
  font-size: 17px;
}

.checklist-progress {
  width: 100%;
  height: 9px;
  accent-color: var(--blue-action);
}

.checklist-groups {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(195px, 100%), 1fr));
  gap: 9px;
}

.checklist-group {
  min-width: 0;
  padding: 10px;
  background: var(--surface-subtle);
  border: 1px solid var(--line);
  border-radius: 9px;
}

.checklist-group ul {
  display: grid;
  gap: 2px;
  list-style: none;
}

.checklist-item {
  display: flex;
  align-items: center;
  gap: 5px;
}

.checklist-task {
  display: flex;
  flex: 1;
  align-items: center;
  gap: 8px;
  min-width: 0;
  min-height: 40px;
  padding: 4px;
  color: var(--text);
  font-size: 14px;
  cursor: pointer;
}

.checklist-task input {
  flex: 0 0 auto;
  width: 18px;
  height: 18px;
  accent-color: var(--blue-action);
}

.checklist-task :checked + span {
  color: var(--muted);
  text-decoration: line-through;
}

.checklist-form {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  gap: 8px;
}

.checklist-form .trip-field:first-child {
  flex: 1 1 190px;
}

.checklist-form .trip-field {
  flex: 0 1 130px;
}

.checklist-select {
  min-width: 0;
  min-height: 40px;
  padding: 6px 8px;
  color: var(--ink);
  font: inherit;
  font-size: 16px;
  font-weight: 400;
  background: #fff;
  border: 1px solid var(--control-line);
  border-radius: 7px;
}

.checklist-select:focus-visible {
  outline: 2px solid var(--focus);
  outline-offset: 2px;
}
</style>
