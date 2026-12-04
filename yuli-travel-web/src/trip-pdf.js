import { buildImagePdf } from './image-pdf.js'
import { formatCost, planningStyles, summarizeCosts } from './trip-planner.js'

const pageSize = { width: 595.28, height: 841.89 }
const margin = 46
const contentBottom = pageSize.height - margin - 18
const contentWidth = pageSize.width - 2 * margin
const fontFamily = '"Microsoft YaHei", "PingFang SC", "Noto Sans CJK SC", sans-serif'
const green = '#14564a'
const ink = '#202b27'
const muted = '#485a52'

function compactNotes(notes) {
  const paragraphs = notes.trim().replace(/\r\n?/g, '\n').replace(/\n(?:[^\S\n]*\n)+/g, '\n\n')
  // 密集手动换行改为自然换行，避免空白撑满页面。
  return paragraphs.split('\n').length > 8 ? paragraphs.replace(/\s+/g, ' ') : paragraphs
}

function wrapText(context, text, width) {
  const lines = []
  for (const paragraph of text.split(/\r\n?|\n/)) {
    let line = ''
    for (const character of paragraph) {
      const candidate = line + character
      if (line && context.measureText(candidate).width > width) {
        lines.push(line.trimEnd())
        line = character.trimStart()
      } else {
        line = candidate
      }
    }
    lines.push(line.trimEnd())
  }
  return lines
}

function paintTripPages(draft, title) {
  const canvas = document.createElement('canvas')
  canvas.width = Math.round(pageSize.width * 2)
  canvas.height = Math.round(pageSize.height * 2)
  const context = canvas.getContext('2d')
  if (!context) throw new Error('Canvas unavailable')

  context.scale(canvas.width / pageSize.width, canvas.height / pageSize.height)
  context.textBaseline = 'top'

  const pages = []
  let top = margin

  function startPage() {
    context.fillStyle = '#fff'
    context.fillRect(0, 0, pageSize.width, pageSize.height)
    top = margin
    if (pages.length) {
      writeText(title, { color: muted })
      top += 12
    }
  }

  function finishPage() {
    context.font = `10px ${fontFamily}`
    context.fillStyle = muted
    context.textAlign = 'right'
    context.fillText(`第 ${pages.length + 1} 页`, pageSize.width - margin, pageSize.height - margin)
    context.textAlign = 'left'

    const dataUrl = canvas.toDataURL('image/jpeg', 0.94)
    const prefix = 'data:image/jpeg;base64,'
    if (!dataUrl.startsWith(prefix)) throw new Error('JPEG encoding failed')
    const bytes = Uint8Array.from(atob(dataUrl.slice(prefix.length)), character => character.charCodeAt(0))
    pages.push({ width: canvas.width, height: canvas.height, bytes })
  }

  function reserve(height) {
    if (top + height > contentBottom) {
      finishPage()
      startPage()
    }
  }

  function layoutText(text, { size = 11, bold = false, color = ink, indent = 0 } = {}) {
    const font = `${bold ? 700 : 400} ${size}px ${fontFamily}`
    const lineHeight = Math.ceil(size * 1.55)
    context.font = font
    const lines = wrapText(context, text, contentWidth - indent)
    return { font, lineHeight, lines, color, indent }
  }

  function drawText({ font, lineHeight, lines, color, indent }, keepWithNext = 0) {
    if (keepWithNext) reserve(lines.length * lineHeight + keepWithNext)

    for (const line of lines) {
      reserve(lineHeight)
      context.font = font
      context.fillStyle = color
      context.fillText(line, margin + indent, top)
      top += lineHeight
    }
  }

  function writeText(text, style, keepWithNext) {
    drawText(layoutText(text, style), keepWithNext)
  }

  function activityHeading(activity) {
    const time = activity.time ? `${activity.time}  ` : ''
    const name = activity.title.replace(/\s+/g, ' ').trim() || '待命名活动'
    return layoutText(time + name, { size: 12, bold: true })
  }

  startPage()
  writeText('郁离·智旅', { bold: true, color: green })
  top += 4
  writeText(title, { size: 26, bold: true, color: green })
  top += 6
  writeText(`${draft.days.length} 天  ·  ${draft.trip.travelers} 人`, { size: 12 })
  if (draft.trip.budget !== null) writeText(`总预算  ${formatCost(draft.trip.budget)}`)

  const costs = summarizeCosts(draft.days.flatMap(day => day.activities))
  const unknown = costs.unknown ? `  ·  ${costs.unknown} 项待估算` : ''
  writeText(`活动已估算  ${formatCost(costs.total)}${unknown}`)

  for (const day of draft.days) {
    top += 18
    const dayName = day.title.replace(/\s+/g, ' ').trim()
    const dayTitle = dayName ? `第 ${day.dayNumber} 天  ·  ${dayName}` : `第 ${day.dayNumber} 天`
    const firstHeading = day.activities.length ? activityHeading(day.activities[0]) : null
    const firstActivitySpace = firstHeading ? firstHeading.lines.length * firstHeading.lineHeight + 18 : 18
    writeText(dayTitle, { size: 16, bold: true, color: green }, 6 + firstActivitySpace)
    top += 6
    if (!day.activities.length) writeText('当天还没有活动。', { color: muted })

    for (const [index, activity] of day.activities.entries()) {
      drawText(index === 0 ? firstHeading : activityHeading(activity), 18)
      if (activity.location.trim()) writeText(`地点  ${activity.location}`, { indent: 12, color: muted })
      const notes = compactNotes(activity.notes)
      if (notes) writeText(`备注  ${notes}`, { indent: 12, color: muted })
      writeText(`费用  ${activity.estimatedCost === null ? '待估算' : formatCost(activity.estimatedCost)}`, {
        indent: 12, color: muted
      })
      top += 9
    }
  }

  finishPage()
  return pages
}

/** 在当前点击事件中生成并下载 PDF，兼容要求下载使用用户手势的浏览器。 */
export function downloadTripPdf(draft) {
  const style = planningStyles[draft.trip.planningStyle]
  const baseTitle = `${draft.trip.destination}行程`
  const title = style ? `${baseTitle} · ${style}` : baseTitle
  const filename = (style ? `${baseTitle}-${style}` : baseTitle).replace(/[<>:"/\\|?*\u0000-\u001f]/g, '-')
  const pdf = buildImagePdf(pageSize, paintTripPages(draft, title))
  const url = URL.createObjectURL(pdf)
  const link = document.createElement('a')
  link.href = url
  link.download = `${filename}.pdf`
  document.body.appendChild(link)
  try {
    link.click()
  } finally {
    link.remove()
    // 给浏览器下载队列留出读取 Blob 的时间。
    setTimeout(() => URL.revokeObjectURL(url), 60_000)
  }
}
