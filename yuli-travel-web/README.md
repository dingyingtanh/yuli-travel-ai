# 郁离·智旅前端

旅行者可以在 Vue 3 界面中生成和编辑每日行程、比较出行方案、维护预算与准备清单，也可以向旅行助手提问，将回复保存到「我的旅行」。

![旅行问答页面展示杭州三日游建议和保存到行程规划的入口](../docs/images/travel-chat.png)

*旅行问答界面，图中使用演示对话。*

## 本地运行

1. 准备 Node.js 24 和 npm 11，按[后端说明](../yuli-travel-server/README.md)先启动应用后端。
2. 在 `yuli-travel-web` 目录安装依赖并启动 Vite。

   ```bash
   npm ci
   npm run dev
   ```

3. 打开 [http://localhost:3000](http://localhost:3000)，创建账号并登录。Vite 将浏览器的 `/api` 请求代理到 `http://localhost:8081`，代理配置位于 [vite.config.js](vite.config.js)。

## 使用

- 在「行程规划」中填写目的地、天数、人数与旅行偏好，生成行程或比较多种方案。
- 在「我的旅行」打开已保存的行程，编辑每天的活动，切换到路线、预算和清单，或下载 PDF。
- 在「旅行问答」输入问题。回复完成后选择「保存到行程规划」，可以在「我的旅行」继续编辑。

## 构建与测试

```bash
node --test tests/*.test.js
npm run build
```

生产构建输出到 `dist/`。部署时由站点将同源的 `/api` 请求转发给后端。
