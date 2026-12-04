<template>
  <section class="route-panel" aria-labelledby="trip-route-title">
    <header class="route-header">
      <h2 id="trip-route-title">路线检查</h2>
      <div class="route-options">
        <label class="trip-field">
          <span>路线日期</span>
          <select v-model="dayNumber" class="route-select" @change="closeCoordinateEditor">
            <option v-for="day in draft.days" :key="day.dayNumber" :value="day.dayNumber">第 {{ day.dayNumber }} 天</option>
          </select>
        </label>
        <label class="trip-field">
          <span>通勤方式</span>
          <select v-model="modeId" class="route-select">
            <option v-for="(mode, id) in routeModes" :key="id" :value="id">{{ mode.label }}</option>
          </select>
        </label>
      </div>
    </header>

    <p class="trip-feedback">
      通勤按直线距离和{{ mode.label }} {{ mode.speed }} 公里/小时估算，实际时间会受道路和路况影响。
    </p>
    <p v-if="busy" class="trip-feedback" role="status">正在重排行程，完成后可以编辑坐标。</p>

    <template v-if="selectedDay?.activities.length">
      <figure v-if="route.positioned" class="route-figure">
        <div class="route-map" aria-hidden="true">
          <span class="route-north">↑ 北</span>
          <span
            v-for="line in plot.segments"
            :key="line.key"
            class="route-path"
            :class="{ 'route-path-arrow': line.width > 0.05 }"
            :style="{
              left: percent(line.left), top: percent(line.top), width: percent(line.width),
              transform: `rotate(${line.angle}rad)`
            }"
          ></span>
          <span
            v-for="marker in plot.markers"
            :key="marker.key"
            class="route-marker"
            :style="{ left: percent(marker.left), top: percent(marker.top) }"
            :title="`第 ${marker.stops.join('、')} 站`"
          >
            {{ marker.stops[0] }}<template v-if="marker.stops.length > 1">+{{ marker.stops.length - 1 }}</template>
          </span>
        </div>
        <figcaption class="trip-feedback">
          坐标示意图 · 已定位 {{ route.positioned }} / {{ selectedDay.activities.length }} 站 · 连线表示相邻的已定位站点
          <template v-if="plot.markers.length < route.positioned"> · 同坐标的站点合并显示</template>
        </figcaption>
      </figure>
      <p v-else class="route-empty trip-feedback">补录活动坐标后，即可查看路线示意和通勤估算。</p>

      <ul v-if="selectedDay.activities.length > 6 || route.detours.length" class="route-warnings" aria-label="路线提醒">
        <li v-if="selectedDay.activities.length > 6">
          当天排了 {{ selectedDay.activities.length }} 项活动，留意每站的停留和通勤时间。
        </li>
        <li v-for="detour in route.detours" :key="detour.start">
          <strong>可能折返</strong> · 第 {{ detour.start }} 到 {{ detour.end }} 站经过第 {{ detour.middle }} 站时，
          两段直线合计 {{ formatDistance(detour.through) }}，首尾直线 {{ formatDistance(detour.direct) }}。
        </li>
      </ul>

      <ol class="route-stops" aria-label="行程站点顺序">
        <li v-for="(activity, index) in selectedDay.activities" :key="activity.id" class="route-stop">
          <div v-if="index > 0" class="route-leg">
            <span>上一站到这里</span>
            <span v-if="route.legs[index - 1].distance !== null">
              直线 {{ formatDistance(route.legs[index - 1].distance) }} · {{ mode.label }}约
              {{ formatDuration(route.legs[index - 1].minutes) }}
            </span>
            <span v-else>待补齐坐标</span>
            <strong v-if="route.legs[index - 1].outOfOrder">本站时间早于上一站</strong>
            <strong v-else-if="route.legs[index - 1].tight">
              时段间隔 {{ formatDuration(route.legs[index - 1].gap) }}，短于通勤估算
            </strong>
          </div>
          <article class="route-activity">
            <span class="stop-number" :aria-label="`第 ${index + 1} 站`">{{ index + 1 }}</span>
            <div class="route-activity-name">
              <span v-if="activity.time" class="trip-feedback">{{ activity.time }}</span>
              <strong>{{ activity.title || '待命名活动' }}</strong>
              <span v-if="activity.location" class="trip-feedback">{{ activity.location }}</span>
              <span v-if="route.points[index]" class="trip-feedback route-coordinates">
                {{ route.points[index].latitude }}°, {{ route.points[index].longitude }}°
              </span>
              <span v-else class="trip-feedback">待补录坐标</span>
            </div>
            <button
              type="button"
              class="trip-button small"
              :aria-expanded="editingId === activity.id"
              :disabled="busy"
              @click="toggleCoordinateEditor(activity)"
            >
              {{ route.points[index] ? '编辑坐标' : '补录坐标' }}
            </button>
            <form v-if="editingId === activity.id" class="coordinate-form" @submit.prevent="saveCoordinates(activity)">
              <label class="trip-field">
                <span>纬度</span>
                <input
                  ref="latitudeInputs"
                  v-model.trim="coordinateForm.latitude"
                  type="text"
                  placeholder="例如 30.57°N"
                  maxlength="48"
                  required
                  :disabled="busy"
                />
              </label>
              <label class="trip-field">
                <span>经度</span>
                <input
                  v-model.trim="coordinateForm.longitude"
                  type="text"
                  placeholder="例如 104.07°E"
                  maxlength="48"
                  required
                  :disabled="busy"
                />
              </label>
              <div class="coordinate-actions">
                <button type="submit" class="trip-button primary" :disabled="busy">保存坐标</button>
                <button
                  v-if="route.points[index]"
                  type="button"
                  class="trip-button remove"
                  :disabled="busy"
                  @click="updateCoordinates(activity, null)"
                >清除坐标</button>
                <button type="button" class="trip-button" @click="closeCoordinateEditor">取消</button>
              </div>
              <p v-if="coordinateError" class="trip-error" role="alert">{{ coordinateError }}</p>
            </form>
          </article>
        </li>
      </ol>
    </template>
    <p v-else class="route-empty trip-feedback">当天还没有活动。</p>
  </section>
</template>

<script setup>
import { computed, nextTick, reactive, ref, watch } from 'vue'
import { hasRouteCoordinates, inspectTripRoute, parseRouteCoordinate, plotTripRoute, routeModes } from '../trip-route.js'

const props = defineProps({
  draft: { type: Object, required: true },
  applyChange: { type: Function, required: true },
  busy: Boolean
})
const dayNumber = ref(props.draft.days[0]?.dayNumber ?? null)
const selectedDay = computed(() => props.draft.days.find(day => day.dayNumber === dayNumber.value) ?? props.draft.days[0])
const modeId = ref('walking')
const mode = computed(() => routeModes[modeId.value])
const route = computed(() => inspectTripRoute(selectedDay.value?.activities ?? [], mode.value.speed))
const plot = computed(() => plotTripRoute(route.value.points))
const editingId = ref(null)
const coordinateForm = reactive({ latitude: '', longitude: '' })
const coordinateError = ref('')
const latitudeInputs = ref([])

watch(() => props.draft.id, () => {
  dayNumber.value = props.draft.days[0]?.dayNumber ?? null
  closeCoordinateEditor()
})
watch(() => selectedDay.value?.activities, (activities) => {
  if (editingId.value && !activities?.some(activity => activity.id === editingId.value)) closeCoordinateEditor()
})

function closeCoordinateEditor() {
  editingId.value = null
  coordinateError.value = ''
}

async function toggleCoordinateEditor(activity) {
  if (props.busy) return
  if (editingId.value === activity.id) {
    closeCoordinateEditor()
    return
  }
  const coordinates = hasRouteCoordinates(activity.coordinates) ? activity.coordinates : null
  coordinateForm.latitude = coordinates ? String(coordinates.latitude) : ''
  coordinateForm.longitude = coordinates ? String(coordinates.longitude) : ''
  coordinateError.value = ''
  editingId.value = activity.id
  await nextTick()
  latitudeInputs.value[0]?.focus()
}

function saveCoordinates(activity) {
  const latitude = parseRouteCoordinate(coordinateForm.latitude, 'latitude')
  const longitude = parseRouteCoordinate(coordinateForm.longitude, 'longitude')
  if (latitude === null || longitude === null) {
    coordinateError.value = '请输入十进制度坐标。纬度范围为 −90° 到 90°，经度范围为 −180° 到 180°。'
    return
  }
  updateCoordinates(activity, { latitude, longitude })
}

async function updateCoordinates(activity, coordinates) {
  const day = selectedDay.value
  if (props.busy || !day?.activities.some(stop => stop.id === activity.id)) return
  try {
    await props.applyChange(props.draft.id, day, {
      ...day,
      activities: day.activities.map(stop => stop.id === activity.id ? { ...stop, coordinates } : stop)
    })
    closeCoordinateEditor()
  } catch (failure) {
    coordinateError.value = failure.message || '无法保存坐标，请重试。'
  }
}

function percent(value) {
  return `${value * 100}%`
}

const kilometerFormat = new Intl.NumberFormat('zh-CN', { maximumFractionDigits: 1 })
function formatDistance(kilometers) {
  if (kilometers === 0) return '0 米'
  if (kilometers < 0.001) return '不足 1 米'
  if (kilometers < 1) return `${Math.round(kilometers * 1000)} 米`
  return `${kilometerFormat.format(kilometers)} 公里`
}

function formatDuration(minutes) {
  if (minutes < 60) return `${minutes} 分钟`
  const hours = Math.floor(minutes / 60)
  const remainder = minutes % 60
  return remainder === 0 ? `${hours} 小时` : `${hours} 小时 ${remainder} 分钟`
}
</script>

<style scoped>
.route-panel {
  display: grid;
  gap: 14px;
  min-width: 0;
  padding: clamp(14px, 3vw, 24px);
  background: #fff;
  border: 1px solid var(--line);
  border-radius: 16px;
  overflow-wrap: anywhere;
}

.route-header,
.route-options,
.coordinate-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
}

.route-header {
  justify-content: space-between;
}

.route-header h2 {
  color: var(--blue-hover);
  font-size: 22px;
}

.route-select {
  min-width: 100px;
  min-height: 40px;
  padding: 6px 8px;
  color: var(--ink);
  font: inherit;
  font-size: 16px;
  background: #fff;
  border: 1px solid var(--control-line);
  border-radius: 7px;
}

.route-select:focus-visible {
  outline: 2px solid var(--focus);
  outline-offset: 2px;
}

.route-figure {
  display: grid;
  gap: 6px;
  margin: 0;
}

.route-map {
  position: relative;
  width: 100%;
  aspect-ratio: 2 / 1;
  color: var(--muted);
  background-color: var(--surface-accent);
  background-image:
    linear-gradient(to right, var(--line) 1px, transparent 1px),
    linear-gradient(to bottom, var(--line) 1px, transparent 1px);
  background-size: 10% 20%;
  border: 1px solid var(--control-line);
  border-radius: 12px;
}

.route-north {
  position: absolute;
  z-index: 1;
  top: 5px;
  right: 5px;
  padding: 3px 7px;
  font-size: 13px;
  font-weight: 700;
  background: #fff;
  border-radius: 6px;
}

.route-path {
  position: absolute;
  height: 2px;
  color: var(--blue);
  background: currentColor;
  transform-origin: 0 50%;
}

.route-path-arrow::after {
  position: absolute;
  top: -3px;
  left: 50%;
  width: 7px;
  height: 7px;
  border-top: 2px solid currentColor;
  border-right: 2px solid currentColor;
  content: '';
  transform: rotate(45deg);
}

.route-marker {
  position: absolute;
  z-index: 1;
  min-width: 24px;
  padding: 3px 4px;
  color: #fff;
  font-size: 12px;
  font-weight: 700;
  line-height: 14px;
  text-align: center;
  white-space: nowrap;
  background: var(--blue-action);
  border: 1px solid #fff;
  border-radius: 20px;
  transform: translate(-50%, -50%);
}

.route-empty,
.route-warnings {
  padding: 9px 12px;
  background: var(--surface-subtle);
  border: 1px solid var(--line);
  border-radius: 8px;
}

.route-warnings {
  padding-left: 28px;
  color: #63441f;
  font-size: 14px;
  line-height: 1.55;
  background: #fff8ed;
  border-color: #ebdac3;
}

.route-stops {
  display: grid;
  gap: 7px;
  min-width: 0;
  list-style: none;
}

.route-leg {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 9px;
  padding: 0 4px 6px;
  color: var(--muted);
  font-size: 13px;
  line-height: 1.4;
}

.route-leg strong {
  color: #78481c;
}

.route-activity {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto;
  align-items: start;
  gap: 8px;
  min-width: 0;
  padding: 9px;
  border: 1px solid var(--line);
  border-radius: 9px;
}

.stop-number {
  display: grid;
  width: 25px;
  height: 25px;
  place-items: center;
  color: var(--blue-hover);
  font-size: 13px;
  font-weight: 700;
  background: var(--surface-accent);
  border-radius: 50%;
}

.route-activity-name {
  display: grid;
  gap: 1px;
  min-width: 0;
}

.route-coordinates {
  font-variant-numeric: tabular-nums;
}

.coordinate-form {
  display: grid;
  grid-column: 1 / -1;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 9px;
  min-width: 0;
  padding-top: 7px;
}

.coordinate-form :is(.coordinate-actions, .trip-error) {
  grid-column: 1 / -1;
}

@media (max-width: 380px) {
  .coordinate-form {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
