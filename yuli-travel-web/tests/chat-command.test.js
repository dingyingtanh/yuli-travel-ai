import assert from 'node:assert/strict'
import test from 'node:test'
import { isSavePlanCommand, needsReplySelection } from '../src/chat-command.js'

test('截图里的保存指令及常见简写直接保存', () => {
  for (const message of ['帮我把这份方案保存到行程规划里面', '保存到行程规划', '保存这份行程吧',
    '请把刚才的安排加入我的旅行。', '将这个方案存入我的行程', '保存一下', '帮我保存']) {
    assert.equal(isSavePlanCommand(message), true, message)
  }
})

test('上一条只有问候或追问时提示点选原方案，简短路线仍可直接保存', () => {
  assert.equal(needsReplySelection('祝你旅途愉快！'), true)
  assert.equal(needsReplySelection('请问您准备哪天出发？'), true)
  assert.equal(needsReplySelection('西湖、灵隐寺和西溪湿地'), false)
})

test('询问用法、否定和复合的规划请求继续走聊天', () => {
  for (const message of ['怎么保存到行程规划？', '先不要把这份方案保存到行程规划里面', '规划一个杭州三日游',
    '保存是什么意思', '帮我规划一个杭州行程，然后保存到我的旅行', '帮我把行李存到车站', '']) {
    assert.equal(isSavePlanCommand(message), false, message)
  }
})
