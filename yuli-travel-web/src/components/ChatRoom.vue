<template>
  <main class="page-shell">
    <section class="chat-room">
      <header class="header">
        <div>
          <h1>旅行问答</h1>
        </div>
        <div class="conversation-tools">
          <label>
            <span>对话历史</span>
            <select :value="conversationId || ''" :disabled="busy" @change="openConversation($event.target.value)">
              <option value="">新对话</option>
              <option v-for="conversation in conversations" :key="conversation.id" :value="conversation.id">
                {{ conversation.title }}
              </option>
            </select>
          </label>
          <button type="button" class="conversation-new" :disabled="busy" @click="openConversation('')">
            <span aria-hidden="true">＋</span> 新建对话
          </button>
        </div>
      </header>

      <div class="chat-messages" ref="messagesContainer">
        <p v-if="historyError" class="message-error" role="alert">{{ historyError }}
          <button type="button" class="plan-action" :disabled="busy" @click="reloadHistory">重试</button>
        </p>
        <p v-if="historyLoading" role="status">正在加载对话…</p>
        <div v-else-if="messages.length === 0" class="welcome-panel">
          <img class="welcome-icon" src="../assets/brand-icon.png" alt="" width="96" height="96">
          <h2>准备去哪里？</h2>
          <p>告诉我目的地、预算、天数或偏好，我可以帮你规划路线、景点和出行建议。</p>
          <div class="suggestions">
            <button type="button" @click="inputMessage = '帮我规划一个 3 天的杭州旅行'">杭州 3 日游 <span aria-hidden="true">↗</span></button>
            <button type="button" @click="inputMessage = '去云南旅游有什么建议？'">云南旅行建议 <span aria-hidden="true">↗</span></button>
            <button type="button" @click="inputMessage = '第一次去日本自由行怎么安排？'">日本自由行 <span aria-hidden="true">↗</span></button>
          </div>
        </div>

        <div
          v-for="(message, index) in messages"
          :key="index"
          :class="['message', message.role]"
        >
          <div v-if="message.role === 'user'" class="avatar">我</div>
          <img v-else class="avatar" src="../assets/brand-icon.png" alt="旅行助手" width="36" height="36">
          <div class="message-content">
            <MarkdownReply v-if="message.kind === 'reply' && message.content" :content="message.content" />
            <span v-else-if="message.content">{{ message.content }}</span>
            <span v-else-if="!message.error" class="typing"><i></i><i></i><i></i></span>
            <p v-if="message.error" class="message-error" role="alert">{{ message.error }}</p>
            <p v-if="message.savedId && message.originalSaved" class="save-notice" role="status">{{ sourceSavedMessage }}</p>
            <button v-if="message.savedId" type="button" class="plan-action"
              @click="$emit('open-draft', message.savedId)">查看已保存行程</button>
            <button v-else-if="message.complete" type="button" class="plan-action"
              :disabled="busy" @click="saveReply(message)">{{ savingReply === message ? 'AI 正在补全行程…' : '保存到行程规划' }}</button>
          </div>
        </div>
      </div>

      <footer class="input-area">
        <textarea
          v-model="inputMessage"
          @keydown.enter.prevent="sendMessage"
          aria-label="旅行问题"
          placeholder="输入旅行问题…"
          :disabled="busy"
        ></textarea>
        <button
          type="button"
          @click="sendMessage"
          :disabled="busy || !inputMessage.trim()"
          class="send-button"
        >
          {{ savingReply ? '整理中' : isLoading ? '生成中' : '发送' }}
        </button>
      </footer>
    </section>
  </main>
</template>

<script>
import { computed, ref, nextTick, onMounted, onBeforeUnmount } from 'vue'
import MarkdownReply from './MarkdownReply.vue'
import { createChatDraft, createChatSourceDraft } from '../chat-itinerary.js'
import { isSavePlanCommand, needsReplySelection } from '../chat-command.js'
import { readEventStream, useSessionRequest } from '../api-session.js'

const historyPath = '/ai/conversations'
const turnsPath = id => `${historyPath}/${encodeURIComponent(id)}/turns`

export default {
  name: 'ChatRoom',
  components: { MarkdownReply },
  props: { saveDraft: { type: Function, required: true } },
  emits: ['open-draft'],
  expose: ['forgetDraft'],
  setup(props) {
    const request = useSessionRequest()
    const messages = ref([])
    const inputMessage = ref('')
    const isLoading = ref(false)
    const historyLoading = ref(false)
    const historyError = ref('')
    const conversations = ref([])
    const conversationId = ref(null)
    const savingReply = ref(null)
    const busy = computed(() => isLoading.value || historyLoading.value || savingReply.value !== null)
    const messagesContainer = ref(null)
    const sourceSavedMessage = '已保存问答原文，稍后可在行程规划中用 AI 整理。'
    let streamController

    const scrollToBottom = () => {
      nextTick(() => {
        if (messagesContainer.value) {
          messagesContainer.value.scrollTop = messagesContainer.value.scrollHeight
        }
      })
    }

    async function saveReply(reply) {
      if (busy.value || !reply.complete || reply.savedId) return
      savingReply.value = reply
      reply.error = ''
      try {
        // 本机写入失败时保留已经整理好的结果，重试无需再次请求模型。
        if (!reply.draft) {
          try {
            reply.draft = await createChatDraft(request, reply.content, reply.question)
          } catch (error) {
            if (!request.isCurrent() || error.status === 401 || error.status === 403) throw error
            // 整理结果不可用时，完整回复仍可作为原文草稿保存。
            reply.draft = createChatSourceDraft(reply.content, reply.question)
            reply.originalSaved = true
          }
        }
        if (!request.isCurrent()) return
        await props.saveDraft(reply.draft)
        reply.savedId = reply.draft.id
      } catch (error) {
        reply.error = error.message || '保存失败，请重试。'
      } finally {
        savingReply.value = null
      }
    }

    async function handleSaveCommand() {
      // 本地回执不参与下一次保存，也不占用模型的会话上下文。
      const reply = messages.value.findLast(message => message.kind === 'reply')
      messages.value.push({ role: 'ai', content: '请先让助手生成旅行方案，再保存到行程规划。' })
      const receipt = messages.value.at(-1)
      if (reply?.complete && !reply.savedId && needsReplySelection(reply.content)) {
        receipt.content = '请在要保存的那条回复下点击「保存到行程规划」。'
      } else if (reply?.complete) {
        const alreadySaved = Boolean(reply.savedId)
        receipt.content = 'AI 正在按天整理活动，并补全时间、地点和预计费用…'
        scrollToBottom()
        await saveReply(reply)
        receipt.savedId = reply.savedId
        if (!reply.savedId) receipt.content = reply.error
        else if (reply.originalSaved) receipt.content = sourceSavedMessage
        else if (alreadySaved) receipt.content = '这份方案已经保存在「我的旅行」里。'
        else receipt.content = '已将这份方案保存到「我的旅行」。'
      } else if (reply) {
        receipt.content = '上一条回复未完整生成。请重新生成，或在前面完整的方案下点击保存。'
      }
      scrollToBottom()
    }

    async function loadTurns(id) {
      const turns = await request(turnsPath(id))
      messages.value = turns.flatMap(turn => [
        { role: 'user', content: turn.question },
        {
          role: 'ai', kind: 'reply', content: turn.answer || '', question: turn.question,
          complete: turn.status === 'completed',
          error: turn.status === 'completed' ? '' : turn.status === 'pending' ? '上一条回复正在生成。' : '这条回复未完整生成。'
        }
      ])
      conversationId.value = id
      scrollToBottom()
    }

    async function reloadHistory() {
      if (busy.value) return
      historyLoading.value = true
      historyError.value = ''
      try {
        conversations.value = await request(historyPath)
        const target = conversationId.value || conversations.value[0]?.id
        if (target) await loadTurns(target)
      } catch (error) {
        historyError.value = error.message || '无法读取对话历史，请重试。'
      } finally {
        historyLoading.value = false
      }
    }
    onMounted(reloadHistory)
    onBeforeUnmount(() => streamController?.abort())

    async function openConversation(id) {
      if (busy.value) return
      historyError.value = ''
      if (!id) {
        conversationId.value = null
        inputMessage.value = ''
        messages.value = []
        return
      }
      historyLoading.value = true
      try {
        await loadTurns(id)
        inputMessage.value = ''
      } catch (error) {
        historyError.value = error.message || '无法打开这段对话。'
      } finally {
        historyLoading.value = false
      }
    }

    async function sendMessage() {
      const userMessage = inputMessage.value.trim()
      if (!userMessage || busy.value) return
      inputMessage.value = ''
      if (isSavePlanCommand(userMessage)) {
        messages.value.push({ role: 'user', content: userMessage })
        await handleSaveCommand()
        return
      }
      isLoading.value = true
      historyError.value = ''
      streamController = new AbortController()
      let reply
      try {
        if (!conversationId.value) {
          const conversation = await request(historyPath, { method: 'POST', body: {}, signal: streamController.signal })
          conversationId.value = conversation.id
          conversations.value.unshift(conversation)
        }
        const id = conversationId.value
        messages.value.push({ role: 'user', content: userMessage },
          { role: 'ai', kind: 'reply', content: '', question: userMessage })
        reply = messages.value.at(-1)
        scrollToBottom()
        await request(turnsPath(id), {
          method: 'POST', body: { message: userMessage }, signal: streamController.signal,
          readStream: response => readEventStream(response, (event, content) => {
            if (event === 'done') {
              reply.complete = Boolean(reply.content.trim())
              return false
            }
            if (event === 'message') reply.content += content
            scrollToBottom()
          })
        })
        if (!reply.complete) throw new Error('连接中断，回复未完整生成，请重试。')
        const refreshed = await request(historyPath).catch(() => null)
        if (refreshed) conversations.value = refreshed
      } catch (error) {
        if (reply) reply.error = error.message || '发送失败，请重试。'
        else {
          historyError.value = error.message || '无法创建对话，请重试。'
          inputMessage.value = userMessage
        }
      } finally {
        streamController = null
        isLoading.value = false
        scrollToBottom()
      }
    }

    function forgetDraft(id) {
      for (const message of messages.value) {
        if (message.savedId !== id) continue
        message.savedId = null
        message.draft = null
        message.originalSaved = false
        if (message.kind !== 'reply') message.content = '这份行程已删除。'
      }
    }

    return {
      messages,
      inputMessage,
      isLoading,
      savingReply,
      busy,
      sourceSavedMessage,
      messagesContainer,
      conversations,
      conversationId,
      historyError,
      historyLoading,
      openConversation,
      reloadHistory,
      forgetDraft,
      sendMessage,
      saveReply
    }
  }
}
</script>

<style scoped>
.page-shell {
  min-height: calc(100dvh - var(--app-header-height, 0px));
  padding: 24px var(--page-gutter);
  background: radial-gradient(ellipse at top right, #e7ecff, transparent 60%), var(--page);
}

.chat-room {
  display: flex;
  flex-direction: column;
  width: min(1060px, 100%);
  height: max(440px, calc(100dvh - var(--app-header-height, 0px) - 48px));
  margin: 0 auto;
  overflow: hidden;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: 20px;
  box-shadow: var(--card-shadow);
}

.header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 18px 26px;
  border-bottom: 1px solid var(--line);
}

.header h1 {
  font-size: 28px;
  font-weight: 800;
}

.conversation-tools {
  display: flex;
  align-items: end;
  flex-wrap: wrap;
  gap: 8px;
  min-width: 0;
}

.conversation-tools label {
  display: grid;
  gap: 4px;
  color: var(--muted);
  font-size: 13px;
  font-weight: 700;
}

.conversation-tools select,
.conversation-new {
  max-width: min(210px, 60vw);
  min-height: 40px;
  padding: 4px 12px;
  border: 1px solid var(--control-line);
  border-radius: 8px;
  background: var(--surface);
  color: var(--ink);
  font: inherit;
  font-size: 14px;
}

.conversation-new {
  color: var(--blue-hover);
  font-weight: 700;
}

.conversation-new:hover:not(:disabled),
.suggestions button:hover,
.plan-action:hover:not(:disabled) {
  background: var(--surface-accent);
}

.conversation-new:not(:disabled) {
  cursor: pointer;
}

.save-notice {
  color: var(--blue-hover);
  margin-top: 8px;
}

.chat-messages {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 26px;
  background: var(--surface-subtle);
}

.welcome-panel {
  max-width: 560px;
  margin: clamp(16px, 8vh, 78px) auto 0;
  text-align: center;
  color: var(--muted);
}

.welcome-icon {
  display: block;
  margin: 0 auto 12px;
  filter: drop-shadow(0 8px 12px #2861e631);
}

.welcome-panel h2 {
  margin-bottom: 10px;
  color: var(--ink);
  font-size: clamp(26px, 4vw, 36px);
}

.welcome-panel p {
  margin: 0 auto 22px;
  max-width: 460px;
  line-height: 1.7;
}

.suggestions {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 10px;
}

.suggestions button {
  min-height: 40px;
  padding: 7px 13px;
  color: var(--blue-hover);
  font: inherit;
  font-size: 14px;
  font-weight: 700;
  background: var(--surface);
  border: 1px solid var(--control-line);
  border-radius: 10px;
  cursor: pointer;
}

.suggestions span {
  margin-left: 4px;
}

.message {
  display: flex;
  align-items: flex-end;
  gap: 10px;
  margin-bottom: 18px;
}

.message.user {
  flex-direction: row-reverse;
}

.message.ai {
  align-items: flex-start;
}

.avatar {
  display: grid;
  flex: 0 0 36px;
  place-items: center;
  width: 36px;
  height: 36px;
  color: var(--blue-hover);
  font-size: 13px;
  font-weight: 800;
  border-radius: 50%;
  background: var(--surface-accent);
}

.message.ai .avatar {
  border-radius: 0;
  background: transparent;
}

.message-content {
  max-width: min(70%, 620px);
  padding: 13px 16px;
  color: var(--text);
  line-height: 1.7;
  overflow-wrap: anywhere;
  white-space: pre-wrap;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: 18px 18px 18px 6px;
  box-shadow: 0 4px 14px #192e680b;
}

.message.user .message-content {
  color: #fff;
  background: var(--blue-action);
  border-color: transparent;
  border-radius: 18px 18px 6px 18px;
}

.message.ai .message-content {
  min-width: 0;
  max-width: min(calc(100% - 46px), 720px);
  padding: 18px 22px;
  white-space: normal;
  border-radius: 6px 18px 18px;
  box-shadow: 0 4px 18px rgba(15, 23, 42, 0.05);
}

.typing {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 20px;
}

.plan-action {
  display: block;
  margin-top: 12px;
  min-height: 40px;
  padding: 6px 12px;
  color: var(--blue-hover);
  font: inherit;
  font-size: 14px;
  font-weight: 700;
  background: var(--surface-subtle);
  border: 1px solid var(--control-line);
  border-radius: 8px;
  cursor: pointer;
}

.message-error {
  margin-top: 8px;
  color: #9a3412;
}

.typing i {
  width: 6px;
  height: 6px;
  background: var(--blue);
  border-radius: 50%;
  animation: blink 1s infinite ease-in-out;
}

.typing i:nth-child(2) {
  animation-delay: 0.15s;
}

.typing i:nth-child(3) {
  animation-delay: 0.3s;
}

.input-area {
  display: flex;
  align-items: flex-end;
  gap: 12px;
  padding: 18px;
  background: var(--surface);
  border-top: 1px solid var(--line);
}

.input-area textarea {
  flex: 1;
  min-width: 0;
  height: 56px;
  max-height: 140px;
  padding: 16px 18px;
  color: var(--ink);
  font: inherit;
  font-size: 16px;
  line-height: 1.5;
  resize: none;
  background: var(--surface-subtle);
  border: 1px solid var(--control-line);
  border-radius: 12px;
}

.input-area textarea:disabled {
  cursor: not-allowed;
}

.send-button {
  flex: none;
  min-width: 92px;
  height: 56px;
  padding: 0 22px;
  color: #fff;
  font: inherit;
  font-weight: 800;
  background: var(--blue-action);
  border: none;
  border-radius: 12px;
  cursor: pointer;
}

.send-button:hover:not(:disabled) {
  background: var(--blue-hover);
}

.send-button:disabled {
  opacity: 0.48;
  cursor: not-allowed;
  box-shadow: none;
}

@keyframes blink {
  0%, 80%, 100% {
    opacity: 0.35;
    transform: translateY(0);
  }
  40% {
    opacity: 1;
    transform: translateY(-3px);
  }
}

@media (max-width: 640px) {
  .page-shell {
    padding: 0;
  }

  .chat-room {
    height: max(440px, calc(100dvh - var(--app-header-height, 0px)));
    border: 0;
    border-radius: 0;
  }

  .header {
    align-items: flex-start;
    flex-wrap: wrap;
    gap: 10px;
    padding: 14px 18px;
  }

  .header h1 {
    font-size: 22px;
  }

  .chat-messages {
    padding: 18px;
  }

  .welcome-panel {
    margin-top: clamp(8px, 4vh, 38px);
  }

  .message-content {
    max-width: calc(100% - 54px);
  }

  .message.ai .message-content {
    padding: 13px 14px;
  }

  .input-area {
    padding: 12px;
  }

  .input-area textarea {
    padding-inline: 12px;
  }

  .send-button {
    min-width: 74px;
    padding: 0 14px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .typing i {
    animation: none;
  }
}

@media (max-width: 430px) {
  .welcome-panel {
    margin-top: 8px;
  }

  .welcome-icon {
    width: 76px;
    height: 76px;
  }

  .welcome-panel p {
    margin-bottom: 16px;
  }
}

@media (max-height: 500px) {
  .page-shell {
    padding-block: 0;
  }

  .chat-room {
    height: max(240px, calc(100dvh - var(--app-header-height, 0px)));
  }

  .header {
    padding: 8px 16px;
  }

  .chat-messages {
    padding: 12px 16px;
  }

  .welcome-panel {
    display: grid;
    grid-template-columns: auto minmax(0, 1fr);
    align-items: center;
    gap: 4px 10px;
    margin-top: 0;
    text-align: left;
  }

  .welcome-icon {
    grid-row: span 2;
    width: 52px;
    height: 52px;
    margin: 0;
  }

  .welcome-panel h2 {
    margin: 0;
    font-size: 22px;
  }

  .welcome-panel p {
    margin: 0;
    font-size: 14px;
  }

  .suggestions {
    grid-column: 1 / -1;
    justify-content: flex-start;
    gap: 6px;
    margin-top: 4px;
  }

  .input-area {
    padding: 10px 12px;
  }

  .input-area textarea,
  .send-button {
    height: 46px;
  }

  .input-area textarea {
    padding: 10px 12px;
  }
}
</style>
