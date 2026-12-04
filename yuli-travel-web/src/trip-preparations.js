import { reactive, ref } from 'vue'
import { tripPath } from './trip-planner.js'

/** 每类准备记录从当前账号加载，确认服务端写入后再更新界面。 */
export function usePreparationItems(request, draftId, kind, isValid) {
  const path = tripPath(draftId) + '/preparations/' + encodeURIComponent(kind)
  const items = reactive(new Map())
  const pending = ref(false)
  const loadError = ref('')
  const unreadable = ref(false)

  async function load() {
    if (pending.value) return
    pending.value = true
    loadError.value = ''
    try {
      const result = await request(path)
      if (!result?.items || Array.isArray(result.items) || typeof result.items !== 'object') {
        throw new Error('没有收到有效的准备记录，请重试。')
      }
      items.clear()
      unreadable.value = false
      for (const [id, value] of Object.entries(result.items)) {
        if (isValid(value)) items.set(id, value)
        else unreadable.value = true
      }
    } catch (error) {
      loadError.value = error.message || '加载记录失败，请重试。'
    } finally {
      pending.value = false
    }
  }

  async function write(id, method, value) {
    if (pending.value || loadError.value) throw new Error('请等待记录加载或保存完成。')
    pending.value = true
    try {
      await request(path + '/' + encodeURIComponent(id), { method, body: method === 'PUT' ? { value } : undefined })
      if (method === 'DELETE') items.delete(id)
      else items.set(id, value)
    } finally {
      pending.value = false
    }
  }

  load()
  return { items, pending, loadError, unreadable, load,
    save: (id, value) => write(id, 'PUT', value),
    remove: id => write(id, 'DELETE') }
}
