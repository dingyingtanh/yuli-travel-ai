const courtesy = /^(?:请问能不能|能不能|能否|可以|我想|请|麻烦)?(?:帮我|帮忙|给我|替我)?/
const target = '(?:我的)?(?:行程规划库?|行程库|旅行规划|旅行|行程列表|行程|旅行清单)(?:里面?|中|内)?'
const plan = '(?:(?:刚才|上面|上述|前面|刚刚)的?)?(?:它|[这该那上]一?[份个条段套]?)?(?:旅行|旅游|出行|行程)?(?:方案|规划|计划|路线|安排|回复|行程|攻略)?'
const save = '(?:保存|收藏|存储|存)(?:一下|起来|下来|好)?'
const into = '(?:到|进|至|入)?' + target
const saveObject = new RegExp('^(?:(?:把|将)?' + plan + save + '|' + save + plan + ')(?:' + into + ')?$')
const addToPlanner = new RegExp('^(?:把|将)?' + plan + '(?:添加|加入|收录|存入)' + into + '$')

/** 仅将独立的肯定保存请求作为本机操作，其他问题继续交给聊天服务。 */
export function isSavePlanCommand(message) {
  const text = message.trim().replace(/\s+/g, '').replace(/[，,。.!！?？]+$/, '').replace(courtesy, '')
  const command = text.replace(/[吧哦吗么]$/, '')
  return saveObject.test(command) || addToPlanner.test(command)
}

/** 紧跟在方案后的简短寒暄或追问可能改变“这份”的指向，请用户点选原回复。 */
export function needsReplySelection(content) {
  const text = content.trim()
  if (text.includes('\n')) return false
  return /^(?:好的?|没问题|不客气|不用谢|祝[你您](?:们)?(?:旅途|旅行|游玩|玩得)(?:愉快|开心))[哦呀啦呢！!。.\s]*$/.test(text)
    || /^[^。！!？?\n]{1,80}[？?]$/.test(text)
}
