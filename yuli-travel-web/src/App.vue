<template>
  <div class="app-shell">
    <header class="app-header">
      <div class="app-header-inner">
        <div class="brand">
          <img class="brand-mark" src="./assets/brand-icon.png" alt="" width="44" height="44">
          <span class="brand-name">
            <strong>郁离·智旅</strong>
            <span lang="en">Yuli Travel AI</span>
          </span>
        </div>
        <nav v-if="session?.username" class="app-nav" aria-label="主导航">
          <button type="button" :aria-pressed="view === 'planner'" @click="view = 'planner'">行程规划</button>
          <button type="button" :aria-pressed="view === 'chat'" @click="view = 'chat'">旅行问答</button>
          <button type="button" class="logout-button" :disabled="accountBusy" @click="logout">退出</button>
        </nav>
      </div>
    </header>
    <p v-if="accountError && session?.username" class="account-error shell-error" role="alert">{{ accountError }}</p>
    <template v-if="session?.username">
      <TripPlanner :key="'plan-' + sessionKey" ref="planner" v-show="view === 'planner'" :active="view === 'planner'"
        @delete-draft="chat?.forgetDraft($event)" />
      <ChatRoom :key="'chat-' + sessionKey" ref="chat" v-show="view === 'chat'" :save-draft="saveChatDraft" @open-draft="openDraft" />
    </template>
    <main v-else class="account-page">
      <div class="account-layout">
        <section class="account-hero" aria-label="郁离·智旅介绍">
          <div class="hero-visual">
            <img src="./assets/brand-illustration.png" alt="" width="512" height="512">
          </div>
          <div class="hero-copy">
            <p class="hero-slogan">智启旅程，<br><span>探索无限。</span></p>
            <p>规划每日路线，管理预算和出发清单，随时咨询旅行助手。</p>
          </div>
        </section>
        <section class="account-panel" aria-labelledby="account-title">
          <h1 id="account-title">{{ registering ? '创建账号' : '登录郁离·智旅' }}</h1>
          <p class="account-description">{{ registering ? '创建账号后，可以保存你的旅行计划。' : '登录后查看你的行程和对话历史。' }}</p>
          <p v-if="accountError" class="account-error" role="alert">{{ accountError }}</p>
          <p v-if="!session && !accountError && !sessionPaused" class="account-status" role="status">正在连接…</p>
          <button v-if="!session && (accountError || sessionPaused)" type="button" class="account-primary account-status"
            @click="refreshSession()">连接账号</button>
          <form v-if="session" @submit.prevent="submitAccount">
            <label>用户名
              <input v-model.trim="username" autocomplete="username" minlength="3" maxlength="64" required />
            </label>
            <label>密码
              <input v-model="password" type="password" :autocomplete="registering ? 'new-password' : 'current-password'"
                :minlength="registering ? 8 : undefined" maxlength="72" required />
            </label>
            <button type="submit" class="account-primary" :disabled="accountBusy">
              {{ registering ? '注册并登录' : '登录' }}
            </button>
            <div class="account-switch">
              <span>{{ registering ? '已有账号？' : '还没有账号？' }}</span>
              <button type="button" :disabled="accountBusy" @click="toggleRegistration">
                {{ registering ? '返回登录' : '创建账号' }}
              </button>
            </div>
          </form>
        </section>
      </div>
    </main>
  </div>
</template>

<script setup>
import { onMounted, onBeforeUnmount, provide, ref, shallowRef } from 'vue'
import ChatRoom from './components/ChatRoom.vue'
import TripPlanner from './components/TripPlanner.vue'
import { createSessionRequest, sessionRequestKey } from './api-session.js'

const view = ref('planner')
const planner = ref(null)
const chat = ref(null)
const session = shallowRef(null)
const sessionKey = ref(0)
const accountBusy = ref(false)
const accountError = ref('')
const sessionPaused = ref(false)
const registering = ref(false)
const username = ref('')
const password = ref('')
let sessionRefresh
let channel
let revision = 0

provide(sessionRequestKey, () => session.value.scope.request)

function replaceSession(data) {
  session.value?.scope.close()
  sessionKey.value += 1
  view.value = 'planner'
  session.value = data ? {
    ...data,
    scope: createSessionRequest(data.csrfToken, syncSession)
  } : null
}

async function refreshSession() {
  if (sessionRefresh) return sessionRefresh
  sessionPaused.value = false
  const currentRevision = revision
  const scope = createSessionRequest()
  sessionRefresh = scope.request('/auth/session')
    .then(data => {
      if (currentRevision !== revision) return
      if (session.value?.username !== data.username || session.value?.csrfToken !== data.csrfToken) {
        replaceSession(data)
      }
      accountError.value = ''
    })
    .catch(error => {
      if (currentRevision === revision && !session.value) accountError.value = error.message
    })
    .finally(() => { sessionRefresh = null })
  return sessionRefresh
}

function syncSession(event) {
  revision += 1
  replaceSession(null)
  // 退出后的后台标签页等待聚焦，避免各自创建匿名会话并争用同一个 Cookie。
  sessionPaused.value = event?.data === 'logged-out'
  if (sessionPaused.value) return
  if (sessionRefresh) sessionRefresh.then(refreshSession)
  else refreshSession()
}

function refreshOnFocus() {
  if (!accountBusy.value) refreshSession()
}

onMounted(() => {
  channel = typeof BroadcastChannel === 'function' ? new BroadcastChannel('yuli-travel-account') : null
  if (channel) channel.onmessage = syncSession
  window.addEventListener('focus', refreshOnFocus)
  refreshSession()
})
onBeforeUnmount(() => {
  revision += 1
  session.value?.scope.close()
  channel?.close()
  window.removeEventListener('focus', refreshOnFocus)
})

function toggleRegistration() {
  registering.value = !registering.value
  password.value = ''
  accountError.value = ''
}

async function submitAccount() {
  if (!session.value || accountBusy.value) return
  accountBusy.value = true
  accountError.value = ''
  const currentRevision = ++revision
  const endpoint = registering.value ? '/auth/register' : '/auth/login'
  const body = { username: username.value, password: password.value }
  try {
    let data
    try {
      data = await session.value.scope.request(endpoint, { method: 'POST', body })
    } catch (error) {
      if (error.status !== 403 || currentRevision !== revision) throw error
      if (sessionRefresh) await sessionRefresh
      await refreshSession()
      if (currentRevision !== revision || !session.value || session.value.username) return
      data = await session.value.scope.request(endpoint, { method: 'POST', body })
    }
    if (currentRevision !== revision) return
    revision += 1
    replaceSession(data)
    channel?.postMessage('session-changed')
  } catch (error) {
    if (currentRevision === revision) {
      accountError.value = error.message || '登录未完成，请重试。'
    }
  } finally {
    password.value = ''
    accountBusy.value = false
  }
}

async function logout() {
  if (!session.value?.username || accountBusy.value) return
  accountBusy.value = true
  const currentRevision = ++revision
  try {
    await session.value.scope.request('/auth/logout', { method: 'POST' })
    if (currentRevision !== revision) return
    revision += 1
    replaceSession(null)
    accountError.value = ''
    registering.value = false
    channel?.postMessage('logged-out')
    if (sessionRefresh) await sessionRefresh
    await refreshSession()
  } catch (error) {
    if (currentRevision === revision) {
      if (error.status === 401 || error.status === 403) await refreshSession()
      if (session.value?.username) accountError.value = error.message || '退出失败，请重试。'
    }
  } finally {
    accountBusy.value = false
  }
}

function saveChatDraft(draft) {
  return planner.value.saveChatDraft(draft)
}

async function openDraft(id) {
  const currentSession = session.value
  await planner.value.selectDraft(id)
  if (session.value === currentSession) view.value = 'planner'
}
</script>

<style scoped>
.app-shell {
  --app-header-height: 71px;
}

.app-header {
  background: var(--surface);
  border-bottom: 1px solid var(--line);
}

.app-header-inner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  width: min(var(--workspace-width), 100%);
  min-height: calc(var(--app-header-height) - 1px);
  margin-inline: auto;
  padding-inline: var(--page-gutter);
}

.brand,
.app-nav {
  display: flex;
  align-items: center;
  white-space: nowrap;
}

.brand {
  gap: 8px;
}

.brand-mark {
  flex: none;
  display: block;
}

.brand-name {
  display: grid;
  line-height: 1.2;
}

.brand-name strong {
  font-size: 17px;
  font-weight: 800;
}

.brand-name span {
  margin-top: 3px;
  color: var(--muted);
  font-size: 11px;
  letter-spacing: 0.04em;
}

.app-nav {
  gap: 4px;
}

.app-nav button {
  min-height: 40px;
  padding: 6px 15px;
  color: var(--muted);
  font: inherit;
  font-size: 14px;
  font-weight: 650;
  border: 0;
  border-radius: 9px;
  background: transparent;
  cursor: pointer;
}

.app-nav button:hover:not(:disabled),
.app-nav button[aria-pressed="true"] {
  color: var(--blue-hover);
  background: var(--surface-accent);
}

.app-nav button[aria-pressed="true"] {
  font-weight: 750;
}

.app-nav .logout-button {
  margin-left: 8px;
}

.account-page {
  display: grid;
  min-height: calc(100dvh - var(--app-header-height));
  padding: clamp(24px, 5vw, 64px) var(--page-gutter);
  place-items: center;
  background: radial-gradient(ellipse at 94% 0%, #e7ecff, transparent 54%), var(--page);
}

.account-layout {
  display: grid;
  grid-template-columns: 1.08fr 1fr;
  width: min(100%, 1010px);
  min-height: 550px;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: 26px;
  box-shadow: 0 24px 62px #2037731c;
}

.account-hero {
  position: relative;
  isolation: isolate;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  min-width: 0;
  padding: 20px clamp(28px, 5vw, 56px) 42px;
  overflow: hidden;
  border-radius: 25px 0 0 25px;
  color: #fff;
  background:
    radial-gradient(ellipse at 50% 16%, #2572d270 0%, transparent 58%),
    radial-gradient(ellipse at 110% 82%, color-mix(in srgb, var(--purple) 48%, transparent), transparent 52%),
    linear-gradient(140deg, var(--night), var(--night-blue));
}

.account-hero::before {
  position: absolute;
  z-index: -1;
  inset: 0;
  background: repeating-radial-gradient(ellipse at 52% 29%, transparent 0 31px, #a9d3ff24 32px 33px, transparent 34px 58px);
  mask-image: linear-gradient(#000 14%, transparent 90%);
  content: "";
}

.hero-visual {
  display: grid;
  min-height: 280px;
  place-items: center;
}

.hero-visual img {
  display: block;
  width: min(90%, 300px);
  height: auto;
  filter: drop-shadow(0 22px 28px #06133090);
}

.hero-copy {
  display: grid;
  gap: 14px;
}

.hero-slogan {
  font-size: clamp(34px, 4.8vw, 54px);
  font-weight: 800;
  line-height: 1.16;
  letter-spacing: 0.025em;
}

.hero-slogan span {
  color: color-mix(in srgb, var(--cyan) 44%, white);
}

.hero-copy p:last-child {
  max-width: 32ch;
  color: #dce8ff;
  font-size: 15px;
  line-height: 1.7;
}

.account-panel {
  align-self: center;
  min-width: 0;
  padding: clamp(28px, 5vw, 62px);
}

.account-panel h1 {
  font-size: clamp(25px, 3vw, 34px);
  line-height: 1.25;
}

.account-description,
.account-status {
  margin-top: 8px;
  color: var(--muted);
}

.account-panel form,
.account-panel label {
  display: grid;
  min-width: 0;
}

.account-panel form {
  gap: 18px;
  margin-top: 28px;
}

.account-panel label {
  gap: 7px;
  color: var(--text);
  font-size: 14px;
  font-weight: 650;
}

.account-panel input,
.account-panel button {
  color: inherit;
  font: inherit;
}

.account-panel input {
  min-width: 0;
  min-height: 48px;
  padding: 10px 12px;
  border: 1px solid var(--control-line);
  border-radius: 10px;
  background: var(--surface-subtle);
  color: var(--ink);
  font-size: 16px;
  font-weight: 400;
}

.account-panel button {
  cursor: pointer;
}

.account-panel .account-primary {
  min-height: 48px;
  padding: 9px 20px;
  border: 1px solid transparent;
  border-radius: 10px;
  background: var(--blue-action);
  color: #fff;
  font-weight: 700;
}

.account-primary:hover:not(:disabled) {
  background: var(--blue-hover);
}

.account-panel button:disabled,
.app-nav button:disabled {
  cursor: not-allowed;
  opacity: 0.58;
}

.account-switch {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: center;
  gap: 0 4px;
  color: var(--muted);
  font-size: 14px;
}

.account-switch button {
  min-height: 40px;
  padding-inline: 6px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--blue-hover);
  font-weight: 700;
}

.account-switch button:hover:not(:disabled) {
  text-decoration: underline;
}

.account-error {
  margin-top: 14px;
  padding: 8px 12px;
  color: #842c25;
  background: #fff1ed;
  border-radius: 8px;
  overflow-wrap: anywhere;
}

.shell-error {
  width: min(calc(100% - 2 * var(--page-gutter)), var(--workspace-width));
  margin-inline: auto;
}

@media (max-width: 720px) {
  .account-layout {
    grid-template-columns: minmax(0, 1fr);
    min-height: 0;
    max-width: 450px;
  }

  .account-hero {
    display: grid;
    grid-template-columns: minmax(0, 1fr) clamp(86px, 28vw, 132px);
    align-items: center;
    gap: 8px;
    padding: 20px;
    border-radius: 25px 25px 0 0;
  }

  .hero-visual {
    grid-column: 2;
    grid-row: 1;
    min-height: 0;
  }

  .hero-visual img {
    width: 100%;
  }

  .hero-slogan {
    font-size: clamp(27px, 6vw, 36px);
  }

  .hero-copy p:last-child {
    font-size: 13px;
  }
}

@media (max-width: 430px) {
  .app-shell {
    --app-header-height: 61px;
  }

  .app-header-inner {
    padding-inline: 12px;
  }

  .brand {
    gap: 4px;
  }

  .brand-mark {
    width: 36px;
    height: 36px;
  }

  .brand-name strong {
    font-size: 14px;
  }

  .brand-name span {
    font-size: 10px;
  }

  .app-nav {
    gap: 2px;
  }

  .app-nav button {
    padding-inline: 7px;
    font-size: 13px;
  }

  .app-nav .logout-button {
    margin-left: 0;
  }

  .account-panel {
    padding: 23px 22px;
  }

  .account-panel form {
    gap: 14px;
    margin-top: 20px;
  }
}

@media print {
  .app-header {
    display: none;
  }
}
</style>
