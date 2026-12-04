# TRIP-COPILOT-04 v1.0

2026-12-03，用户以「可以批准」确认第四批 v1.0。范围为对话式单日调整、只读业务工具、Java 校验与本机提交、Actuator 和 Micrometer 观测，以及离线评测和演示说明。

## 从指令到行程变更

```mermaid
flowchart LR
  Draft["浏览器行程草稿"] --> UI["Vue 对话调整"]
  UI -->|"选中日与指令"| API["Spring Boot 预览接口"]
  API -->|"提取并让用户核对条件"| UI
  API -->|"已确认条件"| Model["LangChain4j 模型调用"]
  Model <-->|"读取快照、通勤、费用"| Tools["当日只读业务工具"]
  Model -->|"结构化移动和替换"| Check["Java 按原快照校验"]
  Check -->|"已验证的变更与差额"| UI
  UI -->|"用户确认并核对本机版本"| Draft
  API --> Observe["Micrometer 计时和关联日志"]
```

- 模型使用活动 ID 提议移动或替换。预约锁由用户在现有活动里确认。移动沿用原记录和费用，替换按新旧活动的人民币整元估算计算增量。
- 最早时间用于本次移动或替换的活动。旧安排中有早于该时刻的活动时，预览会提示。整天统一延后或无法确定调整范围时，解析会引导用户澄清。
- 费用增量未知时，预览显示待估算。若设有硬预算，Java 会阻止无法核实的变更。通勤使用坐标直线估时，页面说明待补坐标和估时边界。
- 模型和业务工具只读取当日必要数据。确认时重新读取选中日的本机记录，保存成功后再更新界面。该流程的版本核对以当前浏览器的草稿为准。

## 面试演示

1. 启动已配置模型的前后端，选择一份两天行程。在第 2 天安排下午可调整的活动和 19:00 的晚餐预约。
2. 打开「对话调整」，输入「把下午的活动调到 14:00 以后，保留 19:00 晚餐预约，费用最多增加 100 元」。
3. 点击「解析条件」，在列表核对晚餐的锁定活动 ID。确认最早时间和预算后，点击「生成预览」。
4. 对照原活动、建议、费用差额及通勤提示，再点击「应用调整」。刷新页面核对保存结果。
5. 用另一个标签页修改当天活动，回到原预览尝试应用，演示过期预览如何被拦截。

供应商需要支持函数调用。模型、嵌入和 MCP 的运行配置见[项目索引](../README.md#运行配置)。现有模型密钥通过本机配置文件或环境变量注入。

### 查看本机指标

在后端已有的 profile 后追加 `copilot-observability`。例如已有本机模型配置时，可在 PowerShell 中执行以下命令。

```powershell
$env:SPRING_PROFILES_ACTIVE = 'local,copilot-observability'
.\mvnw.cmd spring-boot:run
```

执行一次预览后，在另一终端查看指标。

```powershell
Invoke-RestMethod 'http://127.0.0.1:8082/actuator/metrics/yuli.copilot.stage?tag=stage:model'
```

可筛选的阶段为 `request`、`model`、`tool` 和 `validation`。终端里的同一个请求 ID 对应同一次预览。阶段指标记录完成或异常，业务校验结论以预览响应为准。管理端口默认用于本机演示，可通过 `YULI_MANAGEMENT_PORT` 调整。

## 复跑离线评测

从后端模块用 JDK 17 执行如下命令。测试使用模型替身、隔离的管理端口和合成行程。

```powershell
.\mvnw.cmd -B -ntp '-Dtest=OfflineCopilotTest,CopilotTelemetryTest,CopilotManagementTest' test
.\mvnw.cmd -B -ntp validate test
```

前端在 Node.js 24 和 npm 11 环境执行 `npm.cmd run build`。首次准备依赖时使用项目锁文件。

## 验收记录

| 检查 | 结果 |
| --- | --- |
| Maven Wrapper `dependency:resolve` | 退出码 0。Actuator 3.4.5 解析到临时 Maven 仓库。 |
| Maven Wrapper 离线 `validate test` | 退出码 0。共 73 项，63 项通过，10 项旧有真实服务测试按配置跳过。新增 23 项对话调整测试和 3 项观测测试全部通过。 |
| `npm.cmd run build` | 退出码 0。最终产物为 `index-D_XdWOv-.js`。 |
| Chrome 与本机 API 替身 | 退出码 0。28 组通过，覆盖主场景、歧义、请求字段范围、异常响应、重复确认、过期预览、保存失败恢复及前三批回归。 |

离线测试覆盖了模型发起工具调用、越界活动 ID、工具预算、超时、锁定冲突、未知费用和管理端口隔离。浏览器还验证了接到费用差额不符或时刻倒序的响应时，界面会拒绝应用。真实模型的结构通过率、约束满足率和耗时待测试配置与费用范围确认后测量。

本机 Maven 运行时，临时仓库作为读写缓存，既有仓库作为依赖来源。使用以下参数复现本次离线命令。

```powershell
$env:JAVA_HOME = 'D:/jdk/jdk-17.0.18+8'
$copilotCache = Join-Path ([IO.Path]::GetTempPath()) 'yuli-copilot-maven-04'
.\mvnw.cmd -B -ntp -o -s 'D:/apache-maven-3.6.3/conf/settings.xml' `
  "-Dmaven.repo.local=$copilotCache" '-Dmaven.repo.local.tail=D:/Program Files/MavenRepository' validate test
```

管理端验收最初遇到测试 API 兼容和夹具加载问题。调整了端口注解导入、Registry 清理方式与独立测试上下文后，复跑通过。

## 回退

撤下新增对话面板、预览接口和 Actuator 配置即可回到第三批。既有浏览器草稿格式支持回退后读取。源文件的 Git 纳管见[项目索引](../README.md#git-版本管理)。
