<template>
  <section class="budget-panel" aria-labelledby="trip-budget-title">
    <header class="panel-header">
      <h2 id="trip-budget-title">预算账本</h2>
      <p class="trip-feedback">行程里的活动费用会自动计入账本，可以为每笔费用指定分类。</p>
    </header>

    <p v-if="loadError" class="trip-error" role="alert">{{ loadError }}
      <button type="button" class="trip-button small" @click="loadBudget">重新载入预算</button>
    </p>
    <p v-else-if="hasReadError" class="trip-error" role="status">部分预算记录格式有误。</p>
    <p v-if="locked && !loadError" class="trip-feedback" role="status">正在同步预算记录…</p>

    <dl class="budget-totals" aria-live="polite">
      <div>
        <dt>已估算总额</dt>
        <dd>{{ formatCost(summary.total) }}</dd>
        <dd v-if="summary.unknownCount" class="trip-feedback">{{ summary.unknownCount }} 项待估算</dd>
      </div>
      <div>
        <dt>总预算</dt>
        <dd>{{ draft.trip.budget === null ? '未设置' : formatCost(draft.trip.budget) }}</dd>
      </div>
      <div v-if="balance !== null">
        <dt>{{ balance < 0 ? '预计超出' : '预算剩余（按已估算）' }}</dt>
        <dd :class="{ 'over-budget': balance < 0 }">{{ formatCost(Math.abs(balance)) }}</dd>
      </div>
    </dl>

    <dl class="budget-categories" aria-label="费用分类汇总">
      <div v-for="category in categories" :key="category.id">
        <dt>{{ category.label }}</dt>
        <dd>{{ formatCost(summary.categories[category.id].total) }}</dd>
        <dd v-if="summary.categories[category.id].unknownCount" class="trip-feedback">
          {{ summary.categories[category.id].unknownCount }} 项待估算
        </dd>
      </div>
    </dl>

    <section aria-labelledby="budget-activities-title">
      <h3 id="budget-activities-title">行程费用</h3>
      <ul v-if="activities.length" class="expense-list">
        <li v-for="activity in activities" :key="activity.id" class="expense-row">
          <div class="expense-name">
            <span class="trip-feedback">第 {{ activity.dayNumber }} 天</span>
            <strong>{{ activity.title || '待命名活动' }}</strong>
          </div>
          <span class="expense-amount">{{ activity.amount === null ? '待估算' : formatCost(activity.amount) }}</span>
          <select :disabled="locked" class="budget-select" :value="activity.category"
            :aria-label="`第 ${activity.dayNumber} 天 ${activity.title || '待命名活动'}的费用分类`"
            @change="changeActivityCategory(activity, $event.target)">
            <option v-for="category in categories" :key="category.id" :value="category.id">{{ category.label }}</option>
          </select>
        </li>
      </ul>
      <p v-else class="trip-feedback">行程还没有活动。</p>
    </section>

    <section aria-labelledby="budget-extra-title">
      <h3 id="budget-extra-title">补充费用</h3>
      <ul v-if="extraExpenses.length" class="expense-list">
        <li v-for="[expenseId, expense] in extraExpenses" :key="expenseId" class="expense-row">
          <div class="expense-name">
            <span class="trip-feedback">{{ labelFor(expense.category) }}</span>
            <strong>{{ expense.title }}</strong>
          </div>
          <span class="expense-amount">{{ formatCost(expense.amount) }}</span>
          <div class="expense-actions">
            <button :disabled="locked" type="button" class="trip-button small" :aria-label="`编辑${expense.title}`"
              @click="editExpense(expenseId, expense)">编辑</button>
            <button :disabled="locked" type="button" class="trip-button small remove" :aria-label="`移除${expense.title}`"
              @click="removeExpense(expenseId)">移除</button>
          </div>
        </li>
      </ul>
      <form class="expense-form" @submit.prevent="submitExpense">
        <label class="trip-field">
          <span>费用名称</span>
          <input :disabled="locked" ref="expenseTitle" v-model.trim="expenseForm.title" placeholder="例如：往返车票" maxlength="100" required />
        </label>
        <label class="trip-field">
          <span>费用分类</span>
          <select :disabled="locked" v-model="expenseForm.category" class="budget-select" required>
            <option value="" disabled>选择分类</option>
            <option v-for="category in expenseCategories" :key="category.id" :value="category.id">
              {{ category.label }}
            </option>
          </select>
        </label>
        <label class="trip-field">
          <span>预计费用（元）</span>
          <input :disabled="locked" v-model.number="expenseForm.amount" type="number" min="0" :max="maxEstimatedCost" step="1" required />
        </label>
        <div class="expense-actions">
          <button :disabled="locked" type="submit" class="trip-button primary">{{ editingId === null ? '添加费用' : '保存费用' }}</button>
          <button :disabled="locked" v-if="editingId !== null" type="button" class="trip-button" @click="resetForm">取消编辑</button>
        </div>
      </form>
    </section>
    <p v-if="error" class="trip-error" role="alert">{{ error }}</p>
  </section>
</template>

<script setup>
import { computed, nextTick, reactive, ref } from 'vue'
import { createLocalId, formatCost, maxEstimatedCost } from '../trip-planner.js'
import { useSessionRequest } from '../api-session.js'
import { usePreparationItems } from '../trip-preparations.js'

const props = defineProps({ draft: { type: Object, required: true } })
const categoryKind = 'budget-category'
const expenseKind = 'budget-expense'
const unclassified = 'unclassified'
const expenseCategories = [
  { id: 'transport', label: '交通' },
  { id: 'lodging', label: '住宿' },
  { id: 'tickets', label: '门票' },
  { id: 'food', label: '餐饮' },
  { id: 'other', label: '其他' }
]
const categories = [...expenseCategories, { id: unclassified, label: '待分类' }]

function isExpenseCategory(value) {
  return expenseCategories.some(category => category.id === value)
}

function isStoredExpense(value) {
  return typeof value?.title === 'string' && value.title.trim().length > 0 && value.title.length <= 100
    && isExpenseCategory(value.category)
    && Number.isInteger(value.amount) && value.amount >= 0 && value.amount <= maxEstimatedCost
    && Number.isFinite(value.createdAt)
}

const request = useSessionRequest()
const categoryRecords = usePreparationItems(request, props.draft.id, categoryKind, value => value === unclassified || isExpenseCategory(value))
const expenseRecords = usePreparationItems(request, props.draft.id, expenseKind, isStoredExpense)
const hasReadError = computed(() => categoryRecords.unreadable.value || expenseRecords.unreadable.value)
const loadError = computed(() => categoryRecords.loadError.value || expenseRecords.loadError.value)
const locked = computed(() => Boolean(loadError.value) || categoryRecords.pending.value || expenseRecords.pending.value)
const assignedCategories = categoryRecords.items
const storedExpenses = expenseRecords.items
function loadBudget() {
  return Promise.all([categoryRecords.load(), expenseRecords.load()])
}
const extraExpenses = computed(() => [...storedExpenses].sort((left, right) => left[1].createdAt - right[1].createdAt))
const activities = computed(() => props.draft.days.flatMap(day => day.activities.map(activity => ({
  id: activity.id,
  title: activity.title,
  dayNumber: day.dayNumber,
  amount: activity.estimatedCost,
  category: assignedCategories.get(activity.id)
    ?? (isExpenseCategory(activity.costCategory) ? activity.costCategory : unclassified)
}))))
const summary = computed(() => {
  const totalsByCategory = Object.fromEntries(categories.map(({ id }) => [id, { total: 0, unknownCount: 0 }]))
  let total = 0
  let unknownCount = 0
  for (const { category, amount } of [...activities.value, ...storedExpenses.values()]) {
    if (amount === null) {
      totalsByCategory[category].unknownCount += 1
      unknownCount += 1
    } else {
      totalsByCategory[category].total += amount
      total += amount
    }
  }
  return { total, unknownCount, categories: totalsByCategory }
})
const balance = computed(() => props.draft.trip.budget === null ? null : props.draft.trip.budget - summary.value.total)
const expenseTitle = ref(null)
const editingId = ref(null)
let newExpenseId
const error = ref('')
const emptyExpense = { title: '', category: '', amount: '' }
const expenseForm = reactive({ ...emptyExpense })

function labelFor(id) {
  return categories.find(category => category.id === id)?.label
}

async function changeActivityCategory(activity, select) {
  const category = select.value
  try {
    await categoryRecords.save(activity.id, category)
    error.value = ''
  } catch {
    select.value = activity.category
    error.value = '无法保存费用分类，请重试。'
  }
}

async function editExpense(id, expense) {
  editingId.value = id
  Object.assign(expenseForm, { title: expense.title, category: expense.category, amount: expense.amount })
  await nextTick()
  expenseTitle.value?.focus()
}

function resetForm() {
  newExpenseId = null
  editingId.value = null
  Object.assign(expenseForm, emptyExpense)
}

async function submitExpense() {
  if (locked.value) return
  const expenseId = editingId.value ?? (newExpenseId ??= createLocalId())
  const expense = { ...expenseForm, createdAt: storedExpenses.get(expenseId)?.createdAt ?? Date.now() }
  if (!isStoredExpense(expense)) {
    error.value = '请填写费用名称、分类和有效金额。'
    return
  }
  try {
    await expenseRecords.save(expenseId, expense)
    error.value = ''
    resetForm()
  } catch {
    error.value = '无法保存补充费用，请重试。'
  }
}

async function removeExpense(id) {
  try {
    await expenseRecords.remove(id)
    if (editingId.value === id) resetForm()
    error.value = ''
  } catch {
    error.value = '无法移除补充费用，请重试。'
  }
}
</script>

<style scoped>
.budget-panel {
  display: grid;
  gap: 18px;
  min-width: 0;
  padding: clamp(14px, 3vw, 24px);
  background: #fff;
  border: 1px solid var(--line);
  border-radius: 16px;
  overflow-wrap: anywhere;
}

.budget-panel h2,
.budget-panel h3 {
  color: var(--blue-hover);
}

.budget-panel h2 {
  font-size: 22px;
}

.budget-panel h3 {
  margin-bottom: 9px;
  font-size: 17px;
}

.panel-header p {
  margin-top: 5px;
}

.budget-totals,
.budget-categories {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(115px, 100%), 1fr));
  gap: 8px;
}

.budget-totals > div,
.budget-categories > div {
  min-width: 0;
  padding: 10px 12px;
  background: var(--surface-subtle);
  border: 1px solid var(--line);
  border-radius: 8px;
}

.budget-totals > div {
  background: var(--surface-accent);
}

.budget-panel dt {
  color: var(--muted);
  font-size: 14px;
}

.budget-panel dt + dd {
  margin-top: 4px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}

.budget-totals dt + dd {
  font-size: clamp(16px, 3vw, 22px);
}

.over-budget {
  color: #882f2a;
}

.expense-list {
  display: grid;
  gap: 4px;
  list-style: none;
}

.expense-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) max-content minmax(105px, max-content);
  align-items: center;
  gap: 8px;
  min-width: 0;
  padding-block: 7px;
  border-bottom: 1px solid var(--line);
}

.expense-name {
  display: grid;
  gap: 2px;
  min-width: 0;
}

.expense-amount {
  color: var(--text);
  font-size: 14px;
  text-align: right;
  font-variant-numeric: tabular-nums;
}

.budget-select {
  width: 100%;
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

.budget-select:focus-visible {
  outline: 2px solid var(--focus);
  outline-offset: 2px;
}

.expense-form,
.expense-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  gap: 8px;
}

.expense-form {
  margin-top: 12px;
}

.expense-form .trip-field {
  flex: 1 1 105px;
}

.expense-form .trip-field:first-child {
  flex-grow: 2;
}

.expense-row .expense-actions {
  justify-content: flex-end;
}

@media (max-width: 380px) {
  .expense-row {
    grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  }

  .expense-row .expense-actions,
  .expense-row .budget-select {
    grid-column: 1 / -1;
  }
}
</style>
