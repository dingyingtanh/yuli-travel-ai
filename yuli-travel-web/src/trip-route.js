const earthRadiusKm = 6371.0088
const coordinatePattern = /^(?:(N|S|E|W|[南北]纬?|[东西]经?)\s*)?([+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:E[+-]?\d+)?)\s*°?\s*(N|S|E|W|[南北]纬?|[东西]经?)?$/
const axes = {
  latitude: { limit: 90, positive: ['N', '北', '北纬'], negative: ['S', '南', '南纬'] },
  longitude: { limit: 180, positive: ['E', '东', '东经'], negative: ['W', '西', '西经'] }
}

const mapWidth = 640
const mapHeight = 320
const mapPadding = 46

export const routeModes = {
  walking: { label: '步行', speed: 4.5 },
  driving: { label: '驾车', speed: 30 }
}

export function parseRouteCoordinate(input, axis) {
  const match = input.normalize('NFKC').toUpperCase().replace(/−/g, '-').trim().match(coordinatePattern)
  const spec = axes[axis]
  if (!spec || !match) return null

  const [, prefix, number, suffix] = match
  if (prefix && suffix) return null
  const heading = prefix ?? suffix
  const magnitude = Math.abs(Number(number))
  if (magnitude > spec.limit) return null
  if (!heading) return Number(number) || 0

  const sign = spec.positive.includes(heading) ? 1 : spec.negative.includes(heading) ? -1 : 0
  if (!sign || (number.startsWith('-') && sign === 1) || (number.startsWith('+') && sign === -1)) {
    return null
  }
  return magnitude === 0 ? 0 : sign * magnitude
}

export function hasRouteCoordinates(coordinates) {
  return Number.isFinite(coordinates?.latitude)
    && Math.abs(coordinates.latitude) <= axes.latitude.limit
    && Number.isFinite(coordinates.longitude)
    && Math.abs(coordinates.longitude) <= axes.longitude.limit
}

function radians(degrees) {
  return degrees * Math.PI / 180
}

function angleFromOrigin(degrees) {
  return ((degrees % 360) + 360) % 360
}

function straightDistance(from, to) {
  const deltaLatitude = radians(to.latitude - from.latitude)
  const deltaLongitude = radians(angleFromOrigin(to.longitude - from.longitude + 180) - 180)
  const component = Math.sin(deltaLatitude / 2) ** 2
    + Math.cos(radians(from.latitude)) * Math.cos(radians(to.latitude)) * Math.sin(deltaLongitude / 2) ** 2
  return 2 * earthRadiusKm * Math.asin(Math.sqrt(Math.min(1, Math.max(0, component))))
}

function minutesSinceMidnight(time) {
  if (!/^(?:[01]\d|2[0-3]):[0-5]\d$/.test(time)) return null
  const [hours, minutes] = time.split(':').map(Number)
  return hours * 60 + minutes
}

function inspectLeg(previous, activity, from, to, speed) {
  const starts = minutesSinceMidnight(previous.time)
  const ends = minutesSinceMidnight(activity.time)
  const gap = starts === null || ends === null ? null : ends - starts
  const distance = from && to ? straightDistance(from, to) : null
  const minutes = distance === null ? null : Math.ceil(distance * 60 / speed)
  return {
    distance,
    minutes,
    gap,
    outOfOrder: gap !== null && gap < 0,
    tight: gap !== null && gap >= 0 && minutes !== null && gap < minutes
  }
}

/**
 * 连续三站的两段直线合计若比首尾直线多出至少 1 公里，
 * 且多出的距离占两段合计的三分之一以上，标记可能折返。
 */
function findDetours(points, legs) {
  const detours = []
  for (let index = 0; index < points.length - 2; index += 1) {
    const previous = legs[index].distance
    const following = legs[index + 1].distance
    if (previous === null || following === null || Math.min(previous, following) < 0.25) continue

    const direct = straightDistance(points[index], points[index + 2])
    const through = previous + following
    if (through - direct >= 1 && direct <= through * (2 / 3)) {
      detours.push({ start: index + 1, middle: index + 2, end: index + 3, through, direct })
    }
  }
  return detours
}

export function inspectTripRoute(activities, speed) {
  const points = activities.map(activity => hasRouteCoordinates(activity.coordinates) ? activity.coordinates : null)
  const legs = activities.slice(1).map((activity, index) =>
    inspectLeg(activities[index], activity, points[index], points[index + 1], speed)
  )
  return {
    points,
    legs,
    positioned: points.filter(Boolean).length,
    detours: findDetours(points, legs)
  }
}

/** 从最大的经度间隙切开圆环，让跨越 180° 经线的近邻保持相邻。 */
function westEdge(points) {
  const longitudes = points.map(point => angleFromOrigin(point.longitude)).sort((left, right) => left - right)
  let largestGap = -1
  let westernmost = longitudes[0]
  for (let index = 0; index < longitudes.length; index += 1) {
    const next = longitudes[index + 1] ?? longitudes[0] + 360
    const gap = next - longitudes[index]
    if (gap > largestGap) {
      largestGap = gap
      westernmost = next % 360
    }
  }
  return westernmost
}

/** 按同一比例缩放南北和东西距离，北向上，重合坐标合并为一个标记。 */
export function plotTripRoute(points) {
  const positioned = points.filter(Boolean)
  if (!positioned.length) return { markers: [], segments: [] }

  const referenceLatitude = positioned.reduce((sum, point) => sum + point.latitude, 0) / positioned.length
  const longitudeScale = Math.max(0.000001, Math.cos(radians(referenceLatitude)))
  const origin = westEdge(positioned)
  const projected = points.map(point => point && {
    x: angleFromOrigin(point.longitude - origin) * longitudeScale,
    y: -point.latitude
  })
  const known = projected.filter(Boolean)
  const minX = Math.min(...known.map(point => point.x))
  const maxX = Math.max(...known.map(point => point.x))
  const minY = Math.min(...known.map(point => point.y))
  const maxY = Math.max(...known.map(point => point.y))
  const scale = Math.min((mapWidth - mapPadding * 2) / (maxX - minX), (mapHeight - mapPadding * 2) / (maxY - minY))
  // 全部坐标重合时，把合并标记放在画面中心。
  const fit = Number.isFinite(scale) ? scale : 0
  const pixels = projected.map(point => point && {
    x: (point.x - (minX + maxX) / 2) * fit + mapWidth / 2,
    y: (point.y - (minY + maxY) / 2) * fit + mapHeight / 2
  })
  const markers = new Map()
  const segments = []
  for (const [index, point] of pixels.entries()) {
    if (!point) continue

    const key = `${point.x},${point.y}`
    const marker = markers.get(key)
    if (marker) marker.stops.push(index + 1)
    else markers.set(key, { key, left: point.x / mapWidth, top: point.y / mapHeight, stops: [index + 1] })

    const next = pixels[index + 1]
    if (!next) continue
    const deltaX = next.x - point.x
    const deltaY = next.y - point.y
    const length = Math.hypot(deltaX, deltaY)
    if (!length) continue
    segments.push({
      key: index,
      left: point.x / mapWidth,
      top: point.y / mapHeight,
      width: length / mapWidth,
      angle: Math.atan2(deltaY, deltaX)
    })
  }
  return { markers: [...markers.values()], segments }
}
