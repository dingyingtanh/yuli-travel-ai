<template>
  <div class="markdown-reply" v-html="html"></div>
</template>

<script>
import { computed } from 'vue'
import MarkdownIt from 'markdown-it'

const markdown = new MarkdownIt({ html: false, breaks: true })

// 模型提供的图片只显示替代文字，避免页面自动向外部地址发起请求。
markdown.renderer.rules.image = (tokens, index, options, env, renderer) => {
  const alt = renderer.renderInlineAsText(tokens[index].children, options, env)
  return markdown.utils.escapeHtml(alt)
}
markdown.renderer.rules.table_open = () => '<div class="reply-table" tabindex="0"><table>\n'
markdown.renderer.rules.table_close = () => '</table></div>\n'

const compactMarker = /^( {0,3})(#{1,6}(?=\p{Script=Han})|[-+*](?=\*\*\S))/mu

function renderReply(content) {
  if (!compactMarker.test(content)) return markdown.render(content)

  // 只补齐普通段落中的紧凑标记，保留代码块内原样文本。
  const lines = content.split(/\r\n?|\n/)
  for (const token of markdown.parse(content, {})) {
    if (token.type !== 'paragraph_open') continue

    const [start, end] = token.map
    for (let line = start; line < end; line += 1) {
      lines[line] = lines[line].replace(compactMarker, '$1$2 ')
    }
  }
  return markdown.render(lines.join('\n'))
}

export default {
  name: 'MarkdownReply',
  props: {
    content: { type: String, required: true }
  },
  setup(props) {
    const html = computed(() => renderReply(props.content))
    return { html }
  }
}
</script>

<style scoped>
.markdown-reply {
  color: var(--text);
  font-size: 15px;
  line-height: 1.85;
  overflow-wrap: anywhere;
}

.markdown-reply :deep(> * + *) {
  margin-block-start: 0.85em;
}

.markdown-reply :deep(h1),
.markdown-reply :deep(h2),
.markdown-reply :deep(h3),
.markdown-reply :deep(h4),
.markdown-reply :deep(h5),
.markdown-reply :deep(h6) {
  color: var(--blue-hover);
  font-weight: 700;
  line-height: 1.45;
}

.markdown-reply :deep(h1),
.markdown-reply :deep(h2) {
  padding-block-end: 6px;
  font-size: 1.25em;
  border-bottom: 1px solid var(--line);
}

.markdown-reply :deep(h3) {
  font-size: 1.08em;
}

.markdown-reply :deep(h4),
.markdown-reply :deep(h5),
.markdown-reply :deep(h6) {
  font-size: 1em;
}

.markdown-reply :deep(strong) {
  color: var(--ink);
  font-weight: 700;
}

.markdown-reply :deep(ul),
.markdown-reply :deep(ol) {
  padding-inline-start: 1.45em;
}

.markdown-reply :deep(li + li),
.markdown-reply :deep(li > * + *) {
  margin-block-start: 0.3em;
}

.markdown-reply :deep(li::marker) {
  color: var(--blue-hover);
  font-weight: 700;
}

.markdown-reply :deep(a) {
  color: var(--blue-hover);
  text-underline-offset: 3px;
}

.markdown-reply :deep(blockquote) {
  padding: 8px 12px;
  background: var(--surface-accent);
  border-inline-start: 3px solid var(--cyan);
  border-radius: 0 8px 8px 0;
}

.markdown-reply :deep(hr) {
  border: 0;
  border-top: 1px solid var(--line);
}

.markdown-reply :deep(code) {
  padding: 0.15em 0.35em;
  color: var(--blue-hover);
  font-family: ui-monospace, Consolas, monospace;
  font-size: 0.9em;
  background: var(--surface-accent);
  border-radius: 4px;
}

.markdown-reply :deep(pre),
.markdown-reply :deep(.reply-table) {
  max-width: 100%;
  overflow-x: auto;
  border: 1px solid var(--line);
  border-radius: 10px;
}

.markdown-reply :deep(pre) {
  padding: 10px 12px;
  background: var(--surface-subtle);
}

.markdown-reply :deep(pre code) {
  padding: 0;
  background: transparent;
}

.markdown-reply :deep(table) {
  width: 100%;
  border-collapse: collapse;
  font-size: 0.93em;
  overflow-wrap: normal;
}

.markdown-reply :deep(th),
.markdown-reply :deep(td) {
  padding: 7px 10px;
  text-align: start;
  vertical-align: top;
}

.markdown-reply :deep(th) {
  color: var(--blue-hover);
  background: var(--surface-accent);
}

.markdown-reply :deep(td) {
  border-top: 1px solid var(--line);
}
</style>
