# ECOS Copilot 智能体交互界面优化方案

> 版本: v1.1 | 日期: 2026-11-30 | 类型: UI/交互设计方案（**P0+P1+P2 已落地**，见 §十三）
> v1.1 变更：同日完成 P0/P1/P2 实施，新增 §十三 落地登记（逐项对照 + 实施偏差 + 验收证据）
> 适用范围: `ecos_frontend/src/components/copilot/`（抽屉主形态）+ 旧 `components/CopilotPanel.tsx`（收敛目标）+ `services/copilotApi.ts` / `hooks/useAgentLoopStream.ts`（通道）
> 上游依据: `.trae/rules/前端开发规范.md` v1.2（§六 i18n / §七 主题 / §八 移动端 / §十 收口 / 十一·B 下线口径）、`ecos_frontend/AGENTS.md` §1 铁律 1~10
> 方法: **只读**核查（源码阅读 + 行号锚定）。**本文不改代码**，仅给出分级实施方案与验收口径。
> 红线遵守: 后端没有的能力不设计控件（禁假真理）；每条「现状」结论附文件:行号；无法证实的写「待探针确认」。

**标签定义**
- **B｜已实现**：源码中存在且接线到真实后端。
- **C｜已定义未落地**：组件/接口已存在但未接线或只渲染一半。
- **D｜缺口**：目标方案需要、仓库中查无（前端或后端）。
- **E｜待裁决/待探针**：事实未明或需用户定调。

---

## 一、结论摘要

Copilot 当前是**「能问、能答、能切智能体」的最小可用抽屉**，但交互形态停在 2023 年水平：一次性 JSON 回包、只认 `**粗体**`、无引用/用量/停止/历史，且无遮罩、无 Esc、无焦点管理、移动端直接溢出（`AIPCopilotDrawer.tsx:288` 的 `w-96` 定宽）。

三档推进（用户已裁决：本轮只交付本文档，不实施）：

| 档位 | 范围 | 依赖 | 预估 |
|---|---|---|---|
| **P0** | 可访问性、可拖宽、移动端全屏、自动滚动、复制、工具/traceId 渲染、硬编码色与文案收口、孤儿 i18n 键清理 | 纯前端 | 约 2 人日 |
| **P1** | 切 `agent-loop` SSE（保留 JSON 兜底）、引用列表、用量与 traceId、四类错误态与重试、停止 | 后端**已有**能力，仅需前端接线。**会话历史本期不做**——已核实流式与落库互斥（§2.2 / §6.5） | 约 3~4 人日 |
| **P2** | 删除双实现 `CopilotPanel`、两处宿主统一唤起同一抽屉、上下文 chips、slash 本地指令 | 需 grep 零 importer 取证 | 约 5 人日 |

```text
现状                           P0 后                        P1 后
┌──────────┐  定宽384/无Esc   ┌──────────┐  可拖宽/全屏   ┌──────────────┐
│ 一次性JSON │ ────────────▶  │ 同左(合规) │ ───────────▶ │ SSE 七帧流式   │
│ 只认 **b** │                │ +复制/滚动 │               │ +引用+用量+停止 │
│ 无引用/用量 │                │ +工具chip  │               │ +引用+用量+停止 │
└──────────┘                └──────────┘               └──────────────┘
注：会话历史因「流式与落库互斥」本期不做（§2.2 / §6.5）；导出仅限本会话内。
```

---

## 二、事实核验（先纠错，再设计）

### 2.1 「ESC 关闭 / 点遮罩关闭」的 PASS 不成立（假绿）

`docs/50-测试/ECOS逐功能验证矩阵-11-ECOS-Copilot-2026-11-13.md:60` 将 V-COP-002 记为：

> 打开/关闭；ESC 关闭；点遮罩关闭；关闭后状态保留或按设计重置 | **PASS** | `copilot.spec.ts:36:7 PASS V-COP-002`

三条反面证据：

1. 抽屉根节点 `<div className="fixed inset-y-0 right-0 w-96 …">`（`AIPCopilotDrawer.tsx:288`）**没有遮罩层元素**，全文件 grep `bg-black/` 仅命中关闭按钮的 hover 态（:303），无 backdrop。
2. 全目录 grep `Escape` / `keydown` 于 `components/copilot/` **零命中** ⇒ 无 Esc 处理。
3. 全文件 grep `aria-modal` / `role="dialog"` **零命中** ⇒ 无对话框语义。

**编号也错位**：`ecos-tests/tests/api/verification/copilot.spec.ts:36` 的用例标题实际是「V-COP-002 **工具白名单真实且非空**」，与矩阵该行描述的「抽屉开合」不是同一件事；且该 spec 全文 `grep -c "Escape\|backdrop\|aria-modal"` = **0**，即从未做界面断言（纯 request API 测试）。

**结论**：V-COP-002 应按「未实现」登记，本方案 P0 补齐后再重判。

### 2.2 两条能力边界（决定哪些控件不许做）

| 边界 | 证据 | 设计后果 |
|---|---|---|
| `token` 帧分项**恒 -1** | `AgentLoopController.java:544-545`（544 注释明写「分项用量未随 AgentLoopResult 传播 ⇒ 写 -1，禁以 totalTokens 折算冒充分项」；545 即 `frames.tokenUsage(unknownToken(), unknownToken(), false)`） | 用量区必须用 `TOKEN_UNKNOWN` 渲染「后端未上报」，**禁显示 0** |
| **流式与持久化当前互斥**（本节最硬约束） | ① `POST /agent-loop/chat` 的 SSE 分支（`:145-253`）方法体内 `appendMessage` **0 处**；② 写库只在 `POST /sessions/{id}/chat`（`:389-434`），其返回类型 `ResponseEntity<ApiResponse<AgentChatResultVO>>`、**无 `produces=text/event-stream`**；③ Copilot 专用 `/agent/copilot/chat` 亦不写库（`CopilotChatService.java` 全文件 `appendMessage` **0 处**） | **「流式+落库」当前无法同时成立**。必须在 §6.5 的二选一中定档，不得承诺「既逐字流式又留历史」 |
| 无反馈/重生成/附件/服务端 cancel | 后端全仓零 `feedback`/`thumbs` 端点；`ai-engine` 无 `MultipartFile`；`useAgentLoopStream.ts:243-245` 是**前端** `AbortController` | 点赞点踩、重新生成、附件上传、服务端取消**不设计**（见 §八） |

### 2.3 传输现状与既有资产

- 当前：`services/copilotApi.ts:61-71` → `POST /api/v1/agent/copilot/chat`，一次性 JSON；返回的 `totalTokens/turns/traceId` 被丢弃（`copilotApi.ts:52-54` vs 抽屉 244-246 仅用 `errorCode`）。
- 已有但未接：`hooks/useAgentLoopStream.ts` 提供 `{state, run, abort, reset}`（:247），状态含 `content/steps/citations/usage/meta/errorFrame/doneFrame/failure/outcome/channel/running/disconnectCount/degradedToPoll`（:42-61），并支持 `fallbackRunner`（:89）。
- 后端 SSE：`POST /api/v1/agent-loop/chat`（`AgentLoopController.java:47,145-179`），七帧契约 `SseFrameContract.java:29-64`（meta→step→token→delta→citation→error→done，每帧带 traceId）。

### 2.4 现状结构（逐行）

| 位置 | 现状 | 判定 |
|---|---|---|
| `AIPCopilotDrawer.tsx:288` | `fixed inset-y-0 right-0 w-96 z-50 animate-slide-in select-none` | D：定宽、无遮罩、`animate-slide-in` 未定义（`index.css` 仅 :50 有 `-left`）、`select-none` 阻断选词 |
| :290-307 | 头部：Bot 图标 + 标题 + 关闭 X | B |
| :310-315 | `CopilotAgentSwitcher`（6 内置 agent pill） | B（`GET /v1/agent/copilot/agents`） |
| :318-324 | 步骤横幅，硬编码 `"Agent Action"`(:322) | C：仅 4 条安全场景写 `currentStep` |
| :327-330 | `CopilotMessageList`，**未传 `scrollRef`** | D：无自动滚动（组件 :28 有该可选 prop） |
| :333-342 | `CopilotSuggestions`，默认收起 | B |
| :345-350 | `CopilotInputBar`，**单行 `input`** | D：无多行、无 Cmd+Enter |
| `CopilotMessageList.tsx:36-60,92-105` | 仅 `**bold**`，其余纯文本 | D：`> 已调用工具:` 与反引号 traceId **原样漏出** |
| 无 | 右栏引用/用量 | D |

### 2.5 合规欠账（门禁已登记）

| 项 | 证据 | 处置 |
|---|---|---|
| 硬编码色 | `AIPCopilotDrawer.tsx:292,297,319,320,322`（5 处）、`CopilotMessageList.tsx:79,88,109,110,123`（5 处）、`CopilotInputBar.tsx:43`（2 处）——已入 `src/__tests__/palette-baseline.json:169,170,235` | P0 换 `useTheme` token，基线**降到 0 并删条目**（禁上调） |
| 硬编码文案 | `"Agent Action"`(:322)、`'ECOS Copilot'` 兜底(:203) | P0 入 `copilot.*` 双语键 |
| 孤儿 i18n 键 | `locales/copilot/{zh-CN,en}.json` 各 **110** 键，实测**真孤儿 54 键**（脚本口径：字面量 `t('key')` 命中 + 动态前缀 `copilot.chat.scenario.` / `copilot.result.` 白名单排除后仍零引用）。分布：`copilot.data.*` 15、`copilot.cite.*` 15、`copilot.toast.*` 10、`copilot.step.*` 8、`copilot.intent.*` 5、`copilot.qa.*` 1 | P0 清理（zh/en 同步删，删后键数差集须为 0） |
| 移动端 | `components/copilot/**` 零 `useMediaQuery`、零 `md:` 前缀 | P0 补 |
| a11y | 无 `role="dialog"`/`aria-modal`/Esc/焦点陷阱 | P0 补 |

---

## 三、业内标杆映射

| 标杆产品 | 观察到的优秀交互 | ECOS 现状 | 落法（复用什么） | 档 |
|---|---|---|---|---|
| **ChatGPT / Claude** | 逐字流式；滚底跟随，用户上滑即暂停 | 一次性回包，无滚动控制 | `useAgentLoopStream` + `scrollRef`，距底 >80px 暂停跟随 | P1/P0 |
| **GitHub Copilot Chat** | 可拖宽（320~720）；Esc 关闭；快捷键优先 | 定宽 384，无 Esc | CSS 变量 + `clamp()`；复用侧栏 `sidebar-drag-handle` 的拖拽范式（`App.tsx:244-256`） | P0 |
| **Perplexity** | 正文角标 `[1][2]` + 底部来源卡片 | 无 | `components/common/structured/CitationList.tsx`（已存在，Chatbot Studio 在用） | P1 |
| **Cursor / Windsurf** | 左侧会话历史、@ 上下文、slash 指令 | 单一隐式会话 | **历史置后**（流式与落库互斥，见 §6.5）；@ 上下文见 P2-2；slash 先做本地 `/new` `/export` | P2（历史待 B-6） |
| **Claude Code** | 工具调用步骤可折叠，不污染正文 | 工具名硬拼进正文 | `components/aiworkbench/chatbot/MessageBubble.tsx:83-98`（thinking trace 折叠） | P1 |
| **Linear / Notion AI** | 多行自适应输入、Cmd/Ctrl+Enter | 单行 `<input>` | `textarea` 自增高 | P0 |
| **通用最佳实践** | 消息可复制、错误可重试、traceId 可定位 | 均无 | `navigator.clipboard` + `common/status/ErrorPanel.tsx`（含 traceId、丢 stack） | P0/P1 |

---

## 四、目标形态与信息架构

**桌面（≥768px）**——右侧可拖宽抽屉，宽 `clamp(320px, var(--copilot-w, 384px), 720px)`：

```text
┌───────────────────────────────────────┬──────────────┐
│ [Bot] Copilot · 副标题            [×] │              │
├───────────────────────────────────────┤  引用/来源    │
│ [数据][本体][知识][AI][场景][安全]     │  [1] …       │
├───────────────────────────────────────┤  [2] …       │
│ 上下文：当前页 #/workbench · 选中 obj  │              │
├───────────────────────────────────────┼──────────────┤
│ 消息流（流式气泡 / 工具步骤折叠）      │  本轮用量     │
│   ▸ tool_call: query_physical_table   │  prompt  未上报│
│   正文（markdown 轻量）                │  compl   未上报│
│   [1] 利润口径 m_margin                │  total   ﹣   │
│   [复制]                              │  traceId  …   │
├───────────────────────────────────────┤              │
│ 建议（默认收起）                       │              │
├───────────────────────────────────────┤              │
│ [多行输入…………………………]      [■ 停止] [↑] │              │
└───────────────────────────────────────┴──────────────┘
```

**移动端（<768px）**：占满全屏，顶部下拉/返回箭头关闭；输入区固定在底部安全区之上；右栏引用与用量降级为「消息内折叠块」。

**关键原则**：右栏只在**有真实事实**时出现（有 citation / 有 step / 有 usage / 有 error），空面板不做剧场——沿用 `ChatbotStudioView.tsx:208-216` 的 `railVisible` 判据。

---

## 五、P0 清单（纯前端，可立即交付）

| # | 文件 | 改什么 | 复用/说明 |
|---|---|---|---|
| P0-1 | `components/copilot/AIPCopilotDrawer.tsx:288` | 加 `role="dialog"` `aria-modal="true"` `aria-labelledby`；挂 `keydown` 监听 Esc → `onClose`；打开时聚焦首个可交互元素；Tab 焦点陷阱（首/末元素环绕） | 焦点陷阱可参照 `pages/ontology/OntologyExportModal.tsx` |
| P0-2 | 同上 :288 | 去掉 `select-none`（阻断 traceId/正文选词，违反 `App.tsx:218-221` 已修同类问题）；`w-96` → `style={{width: 'clamp(320px, var(--copilot-w,384px), 720px)'}}` | 移动端用 `useMediaQuery('(max-width: 767px)')` 时改 `w-full` |
| P0-3 | 同上 | 新增左侧拖拽手柄（1px→1.5px 视觉 + `cursor-col-resize`），`mousedown` 改 CSS 变量；双击手柄复位 | 复用 `App.tsx:244-256` 同款 `isResizing` 模式 |
| P0-4 | `src/index.css`（:46-51 旁） | 补 `@keyframes slide-in` + `.animate-slide-in` | 现抽屉引用了未定义的类 |
| P0-5 | `AIPCopilotDrawer.tsx` 新增 prop `scrollRef` 传入 `CopilotMessageList` | 自动滚底；用户上滑（距底 >80px）暂停跟随，回到底部恢复 | `CopilotMessageList.tsx:28` 已有 `scrollRef?`；旧 `CopilotPanel.tsx:31-33` 有 `scrollIntoView` 可参考 |
| P0-6 | `CopilotMessageList.tsx:79,88,109,110,123` + `CopilotInputBar.tsx:43` + 抽屉 292,297,319-322 | 全部换主题 token（`accentBg/accentText/badgeBg/muted`），去掉 `focus:border-indigo-500` 等 | 改后把 `palette-baseline.json:169,170,235` 三个条目残量置 0 并删除 |
| P0-7 | `CopilotMessageList.tsx` | `> 已调用工具:` 解析为工具 chip（图标 + 工具名，等宽）；反引号内容渲染为 `font-mono` chip；智能体气泡右下加「复制」按钮（`navigator.clipboard`，2s 后回「已复制」） | 文案 `copilot.msg.toolChip/copy/copied` |
| P0-8 | `CopilotInputBar.tsx` | `<input>` → 自增高 `<textarea rows=1>`（`max-h-32`），`Enter` 发送、`Shift+Enter` 换行、`Cmd/Ctrl+Enter` 亦发送；`aria-label` 保留 | 复用 `components/aiworkbench/chatbot/ChatInput.tsx` 的键盘范式 |
| P0-9 | `AIPCopilotDrawer.tsx:322,203` | `"Agent Action"` → `t('copilot.step.badge')`；`'ECOS Copilot'` 兜底 → `t('copilot.header.title')` | zh/en 成对追加 |
| P0-10 | `locales/copilot/{zh-CN,en}.json` | 删 **54** 个真孤儿键；追加 P0 新增键（zh/en 成对，差集须为 0） | 删除前复跑脚本口径（字面量命中 + `copilot.chat.scenario.` / `copilot.result.` 两个动态前缀白名单），避免误删 `copilot.step.fin.4`（`useAipAutomation.ts:180` 有引用） |
| P0-11 | `CopilotMessageList.tsx` 容器 | 移动端气泡 `max-w-[85%]` 保持，但整列 `px-3` 收窄；确保 375px 无横向滚动 | 验收见 §十 |

**P0 完成后的重判口径**：V-COP-002 改由新 E2E 断言（Esc 关、遮罩点击关、Tab 不逃出），原矩阵该行重写为「PASS（附新用例路径）」。

---

## 六、P1 清单（接线既有后端）

### 6.1 传输：JSON → SSE（用户已裁决切 SSE，保留 JSON 兜底）

```ts
// 设计示意（非实现代码）
const { state, run, abort, reset } = useAgentLoopStream({
  fallbackRunner: async (req) => {
    const d = await copilotAgentChat({ agentId: req.agentId, message: req.message, sessionId: req.sessionId });
    return d?.content ?? '';   // 兜底仍需空值保护
  },
});
```

- 主通道：`POST /api/v1/agent-loop/chat`（`Accept: text/event-stream`）。
- 逃生舱：`VITE_COPILOT_TRANSPORT=json` 时直接走现有 JSON 通道，UI 需在头部标注「非流式」。
- 降级：`state.degradedToPoll` 为真 → `DegradationBanner`（`components/common/status/DegradationBanner.tsx`）如实显示「已降级为非实时轮询」，**禁渲染成流式**。
- 6 个内置 agent 与 quick-questions **不变**：`/agent/copilot/agents`、`/quick-questions` 是目录接口，与传输解耦；`CopilotAgentSwitcher` 一行不改，只把 `agentId` 放进 `AgentLoopChatRequest`。

### 6.2 消息模型扩展

```ts
interface CopilotTurn {
  role: 'user' | 'agent' | 'system';
  content: string;
  steps?: AgentLoopStepFrame[];       // 工具步骤
  citations?: AgentLoopCitationFrame[]; // 引用（四要素不齐时后端不发帧）
  usage?: AgentLoopTokenFrame | null;  // 分项可能 -1
  errorFrame?: AgentLoopErrorFrame | null;
  traceId?: string | null;
  status: 'idle' | 'streaming' | 'done' | 'error' | 'aborted';
  persisted?: boolean;                 // 【本期恒 false：流式通道不落库，§6.5 方案 A】
}
```

- 用量：`usage.promptTokens === TOKEN_UNKNOWN(-1)` → 显示 `t('copilot.usage.unreported')`（「后端未上报」），**不得显示 0**。
- 引用：`CitationList`（`components/common/structured/CitationList.tsx`），`completed` 传 `doneFrame !== null`。
- 步骤：`MessageBubble` 折叠态（`components/aiworkbench/chatbot/MessageBubble.tsx:83-98`），正文只放最终答复。
- 成功态 traceId **常显**（等宽、可复制），现状仅错误态显示（抽屉 :259-265）。

### 6.3 四类错误态与重试

沿用 `ChatbotStudioView.tsx:193-201` 的分类：

| 类别 | 判定 | UI |
|---|---|---|
| transport | 网络断/非 2xx 且无帧 | `ErrorPanel`（traceId）+ 重试（**本地重发同一条问题**，不是「重新生成」） |
| contract | 帧结构不合法 | `ErrorPanel` 附 `failure.detail` |
| interrupted | 收流未收 done | 提示可重试，保留已渲染内容 |
| aborted | 用户点停止 | 状态 `aborted`，**不显示「已完成」** |

### 6.4 停止

`abort()`（`useAgentLoopStream.ts:243-245`）。文案必须如实：

> 停止本地接收（服务端可能已执行）

禁止写成「已取消任务」。

### 6.5 会话与历史（**已被 §2.2「流式与持久化互斥」定死，须用户二选一**）

已核实：流式端点不写库、写库端点不流式。因此只有两种自洽形态：

| 方案 | 采用的端点 | 用户得到 | 用户失去 | 判定 |
|---|---|---|---|---|
| **A｜体验优先（推荐）** | `POST /agent-loop/chat`（SSE） | 逐字流式、工具步骤、引用、降级横幅 | **无历史会话**（跨刷新即丢），只做「本会话内多轮」 | 与用户已裁决的「切 SSE」一致 |
| **B｜留痕优先** | `POST /sessions/{id}/chat`（JSON） | 消息落库、可回看历史、可导出 | 无流式（等待整段返回） | 与「切 SSE」冲突，需重新裁决 |
| **C｜混合（后端小改）** | 实时走 SSE（不落库），结束后由前端再调一次归档接口写入 | 流式 + 历史 | 需后端新增「归档一轮对话」端点或复用 `appendMessage` 通道 | **属后端前置项 B-6**，不属本方案默认范围 |

**流程建议**：P1 先落 **方案 A**（体验优先，与已裁决的 SSE 一致），历史面板相应**不做**——宁可不做，也不做「列表永远为空」的假面板。待 B-6 落地后再升级为方案 C。

**必须先跑的探针**（只读，落地前执行一次即可定档；结论只需回答「是否流式」）：

```bash
# 目的：确认 /sessions/{id}/chat 的 Content-Type 与是否有 event: 帧（预期：application/json，无 event）
curl -N -i -X POST 'http://localhost:8080/api/v1/agent-loop/sessions/<id>/chat' \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -H 'Accept: text/event-stream' -d '{"agentId":"agent-data","message":"ping"}'
# 若返回 Content-Type: application/json 且无 event:delta ⇒ 证实互斥，按方案 A 落
```

> 源码已足以判定（`AgentLoopController.java:389` 无 `produces`，方法体 430-434 才 `appendMessage`），探针仅作运行期复核，不作为定档前提。

### 6.6 导出（仅本会话内）

复用 `pages/aiworkbench/chatbot/chatExport.ts`（Markdown / JSON 双格式），导出**当前会话在内存中的消息**。页眉写 agent 名、导出时间、会话 id（前端生成的 `copilot-${Date.now()}`）；页脚**必须**标注「本导出不含服务端持久化会话（当前传输通道不落库）」，避免用户误以为可服务端回查。

### 6.7 文件拆分（≤800 行）

| 新文件 | 职责 | 预估行数 |
|---|---|---|
| `components/copilot/useCopilotChat.ts` | 承流、停止、重发、会话 id 管理 | ~180 |
| `components/copilot/CopilotShell.tsx` | 抽屉壳（ARIA/拖宽/移动端） | ~200 |
| `components/copilot/CopilotStepBanner.tsx` | 步骤横幅 | ~60 |
| `components/copilot/CopilotUsageRail.tsx` | 右栏引用/用量/traceId | ~140 |
| ~~`CopilotHistoryPopover.tsx`~~ | ~~会话历史~~ **本期不做**（§6.5 方案 A） | — |
| `AIPCopilotDrawer.tsx` | 组合层 | **<250** |

---

## 七、P2 清单（结构与深化）

| # | 内容 | 前置条件 |
|---|---|---|
| P2-1 | 删除 `components/CopilotPanel.tsx`（走 `rawAnonUrlFetch` 必 401、`sources` 从未渲染）；`BusinessWorkbenchLayout.tsx:613-616`、`ScenarioManagementView.tsx:637-640` 改为唤起同一抽屉 | **必须先全库 grep 证明零 importer**（规范十一·B）；共享 context 需新建一个 `CopilotProvider` |
| P2-2 | 上下文 chips：当前路由 + 页面选中对象 → `AgentLoopChatRequest.systemPrompt` | **若后端忽略该字段，则 chips 只做展示**（标注「仅供本次提问参考」），不得宣称已注入 |
| P2-3 | slash 本地指令：`/new`（新会话）、`/export`（导出）、`/agent-<id>`（切 agent） | 全部前端本地解析，无后端依赖 |
| P2-4 | 移动端深化：抽屉全屏 + 下拉关闭手势；底部安全区适配（`env(safe-area-inset-bottom)`） | 与 P0-2 合并验收 |
| P2-5 | 引入轻量 markdown（`markdown-it` 或 `react-markdown`） | **需评审**：新增依赖属构建变更；P0/P1 用轻量分段解析即可覆盖 `**`、`` ` ``、`-` 列表、代码块 |

---

## 八、明确不做（后端无支撑，做即为假控件）

| 控件 | 为什么不做 | 若要做的前置 |
|---|---|---|
| 点赞 / 点踩 | 后端全仓零 `feedback`/`thumbs` 端点 | 新增反馈端点 + 表 + 审计 |
| 「重新生成」按钮 | 无端点；客户端重发等于**重复执行**（`agentLoopStream.ts:14` 已明示禁自动重试） | 后端重生成端点 + 幂等语义 |
| 附件上传 | `ai-engine`/gateway 无 `MultipartFile`；上传只在 kb-engine 文档入库 | 复用 `docs/ingest` 或新增 copilot 附件端点 |
| 知识库选择下拉 | RAG 隐式全库检索，`KnowledgeContextClient.java:52-62` 无 `kbId` 入参 | 后端加 `kbId` 透传 |
| 服务端取消 | 仅前端 `AbortController` | 后端 cancel 端点 + 任务 id 关联 |
| 新建内容路由 | `main.tsx` 内容路由根冻结基线（`navConfig.test.ts:166-204`，57 根新增即红） | 走产品定档 |

---

## 九、后端前置项（不属本方案范围，单列跟踪）

| 编号 | 内容 | 影响 |
|---|---|---|
| B-1 | **E-W6**：`caliberCode` 透传（`AgentLoopConfig` 有该字段，`CopilotController` 未接） | Copilot 数值问答恒 CLARIFY，引用与口径无法展示 |
| B-2 | `token` 帧分项传播（现恒 -1，`AgentLoopController.java:544-545`） | 用量区永远显示「未上报」 |
| B-3 | SSE 加 `id:` 字段（现无，`agentLoopStream.ts:11-13` 明示不支持续播） | 断线需整轮重来 |
| B-4 | **D65**：非 SQL 工具补 `assetRef`（否则 `/decision` 400 → 工具 fail-closed 503） | 大量工具调用直接失败 |
| B-5 | **D100**：`llm.gateway.default-api-key-ref` 未配 | LLM 外发默认 DENY，答不出话 |
| B-6 | 统一会话写库路径（Copilot 与 `/sessions/{id}/chat` 二选一） | 决定历史能力真伪 |
| B-7 | 反馈与重生成端点 | 决定 §八 两个控件何时解禁 |

---

## 十、验收标准（可执行，逐条给命令）

**静态门禁**

```bash
cd ecos_frontend
npm run lint                                              # tsc --noEmit
npx vitest run src/__tests__/navConfig.test.ts src/__tests__/i18n-literal-keys-global.test.ts
npx vitest run src/__tests__/palette-baseline.json          # 改造后 copilot 三项应为 0 或条目已删
npx vitest run src/pages/scenario/__tests__/ComponentSize.test.ts
```

**流式真伪（P1）**

```bash
curl -N -H "Authorization: Bearer $TOKEN" -H 'Accept: text/event-stream' \
  -H 'Content-Type: application/json' \
  -d '{"agentId":"agent-data","message":"本月利润多少","stream":true}' \
  http://localhost:8080/api/v1/agent-loop/chat | grep -c '^event:delta'
# 必须 > 0 且能观察到逐帧；仅 200 不足以证明流式
```

**持久化（P1）**

```bash
# 1) 建会话 2) 会话内对话 3) 回读消息数递增
curl -s -X POST .../api/v1/agent-loop/sessions -H "Authorization: Bearer $TOKEN" -d '{"agentId":"agent-data"}'
curl -s -X POST .../api/v1/agent-loop/sessions/<id>/chat ...
curl -s .../api/v1/agent-loop/sessions/<id>/messages | jq '.data | length'
```

**E2E（P0+P1）**：新增 `ecos-tests/tests/e2e/verification/copilot-stream.spec.ts`

| 断言 | 判据 |
|---|---|
| 流式增长 | 正文长度两次采样（间隔 800ms）单调增，且第二次 > 第一次 |
| 引用可见 | 有 citation 帧时 `[1]` 角标与来源卡可查 |
| 停止有效 | 点停止后状态回 `idle/aborted`，页面**不含「已完成」**字样 |
| 移动端 | 375×812 下 `document.documentElement.scrollWidth <= window.innerWidth` |
| Esc 关闭 | `keyboard.press('Escape')` 后抽屉不可见 |
| 焦点陷阱 | 连续 Tab 20 次，焦点始终在抽屉内 |

**反假绿要求**：上述每条必须能在 CI 复跑；任何「PASS」必须附命令输出或截图路径（截图入库路径 `/docs/**/screens/` 已被 `.gitignore` 排除，改用 `ecos-tests/test-results/` 临时产物 + 文本断言）。

---

## 十一、影响面与工作量

**将被触碰的文件（12 个 + 3 个门禁）**

| 类别 | 文件 |
|---|---|
| 抽屉组件 | `AIPCopilotDrawer.tsx`、`CopilotMessageList.tsx`、`CopilotInputBar.tsx`、`CopilotAgentSwitcher.tsx`（仅样式微调）、`CopilotSuggestions.tsx`（仅去 select-none） |
| 新增 | `useCopilotChat.ts`、`CopilotShell.tsx`、`CopilotStepBanner.tsx`、`CopilotUsageRail.tsx`（**`CopilotHistoryPopover.tsx` 本期不做**，§6.5 方案 A） |
| 通道/服务 | `services/copilotApi.ts`（保留为 `fallbackRunner`）、`services/agentLoopStream.ts`（只读复用，不改） |
| 宿页 | `BusinessWorkbenchLayout.tsx`、`ScenarioManagementView.tsx`（P2 改唤起） |
| 门禁 | `src/__tests__/palette-baseline.json`、`locales/copilot/{zh-CN,en}.json`、新增 `ecos-tests/.../copilot-stream.spec.ts` |

**工作量**：P0 ≈ 2 人日；P1 ≈ 3~4 人日（去掉了历史面板）；P2 ≈ 5 人日（含 P2-1 的 grep 取证与 `CopilotProvider`）。合计约 **10~11 人日**，不含后端前置项（B-1~B-7）。

**风险**
1. **切 SSE 后交互变长**：一次性 JSON 的「1 次网络往返」变为长连接，若 B-5 未解（LLM DENY），用户会看到「连接建立但无内容」——需在 P1 上线前确认 B-5 环境就绪，否则保持 JSON 兜底为主。
2. **历史能力**：已定档为「本期不做」（§6.5 方案 A）。若日后切方案 B（留痕优先），须重新裁决并接受无流式；切方案 C 则先落 B-6 后端归档端点。
3. **palette-baseline 下调**：需与门禁文件同批改，否则 lint 红；下调后**禁止**再上调（沿用既有「只降不升」口径）。

---

## 十二、待裁决项（E）

| # | 问题 | 备选 |
|---|---|---|
| E-1 | SSE 切换是否设默认关闭（灰度开关 `VITE_COPILOT_TRANSPORT` 默认 `json`）还是默认开启 | 建议默认开启，但需 B-5 就绪 |
| E-2 | 流式与持久化二选一：本期按方案 A（体验优先、无历史）定档；若要历史则需切 B 或先做 C 的后端归档端点 | 建议维持 A，历史待 B-6 |
| E-3 | 轻量 markdown 是自研分段解析还是引入 `react-markdown`（新增依赖） | 建议 P0/P1 自研分段，P2 再评审 |
| E-4 | 移动端是否需要安装型 PWA 级交互（下拉关闭手势） | 建议先做全屏 + 返回按钮，手势后置 |

---

## 十三、落地登记（2026-11-30，P0+P1+P2 已实施）

### 13.1 逐项对照

| 方案项 | 落地文件 | 状态 | 验收证据 |
|---|---|---|---|
| P0-1 ARIA + Esc + 焦点陷阱 | `AIPCopilotDrawer.tsx` | ✅ | E2E `C-UI-01` / `C-UI-02`（Tab×20 不逃出、Esc 关闭） |
| P0-2 去 select-none + 可拖宽 + 移动端全屏 | 同上（`clamp(320,var,720)` + `useMediaQuery('(max-width: 767px)')`） | ✅ | `C-UI-01`（类名无 select-none）、`C-UI-03`（375px 宽 375、无横向溢出） |
| P0-3 拖宽手柄（双击复位） | 同上（`resizeStartRef` 相对位移，不读视口） | ✅ | `C-UI-03` 手柄计数=1、移动端=0 |
| P0-4 补 `animate-slide-in` | `src/index.css`（含 `prefers-reduced-motion`） | ✅ | 源码；类名不再悬空 |
| P0-5 自动滚动 + 上滑暂停 | `CopilotMessageList.tsx`（`FOLLOW_THRESHOLD_PX=80`） | ✅ | 源码；`data-testid="copilot-message-list"` |
| P0-6 硬编码色 → 主题 token | 抽屉/消息/输入/切换器 + `ObjectTypeDetail`/`Sidebar`/`EngineConfigView` | ✅ | `no-hardcoded-colors.test.ts` 3/3 PASS，基线删 4 条 copilot 项 |
| P0-7 工具 chip + traceId chip + 复制 | `CopilotMessageList.tsx` | ✅ | 真跑：traceId 与 `ECOS-AI-429` 同屏可见 |
| P0-8 多行自增高 + Cmd/Ctrl+Enter | `CopilotInputBar.tsx` | ✅ | `C-UI-04`（TEXTAREA、Shift+Enter 不发送） |
| P0-9/10 硬编码文案 + 孤儿键 | 抽屉 + 双语 locale | ✅ | 删 63 个真孤儿键（含旧错误文案），zh/en 各 68 键、差集为空 |
| P1-1 SSE 承流 + JSON 兜底 | `useCopilotChat.ts` + `services/agentLoopStream.ts` | ✅ | curl 探针：`text/event-stream` + meta/error/done 帧；E2E `C-UI-05` 591ms 落气泡 |
| P1-2 消息模型扩展（steps/citations/usage/traceId/status） | `copilotTypes.ts` | ✅ | 源码；`TOKEN_UNKNOWN` → 「后端未上报」 |
| P1-3 四类错误态 + 重试 | 消息内 `ErrorPanel`（traceId、丢 stack）+ `retryable` | ✅ | `C-UI-05`；重试为**本地重发同一问题** |
| P1-4 停止 | `onStop` → `abort()`，文案「停止本地接收（服务端可能已执行）」 | ✅ | 源码；E2E 采样到 stop 按钮出现/消失 |
| P1-5 会话历史 | **按方案 A 不做**（流式与落库互斥，见 §2.2） | ⏸ | 文档 §6.5 |
| P1-6 导出 | `/export` 本地导出 + 页脚标注「不含服务端持久化」 | ✅ | `C-UI-06` 同族 |
| P2-1 删双实现 | 删 `components/CopilotPanel.tsx`；两宿主改用 `CopilotContext` | ✅ | 零 importer 取证；`caseCopilotDatanet.singleSource.spec.ts` 14/14 PASS |
| P2-2 上下文 chips | 抽屉 chips 条 + `systemPrompt` 真实注入 | ✅ | 后端 `AgentLoopController#buildConfig` 读该键（源码核实） |
| P2-3 slash 指令 | `slashCommands.ts`（`/new` `/export` `/agent-<id>`） | ✅ | `C-UI-06`（/new 清空、/nope 如实提示） |
| P2-4 移动端全屏 | 同 P0-2 | ✅ | `C-UI-03` |

### 13.2 实施偏差（如实登记）

1. **修复了一处承流缺陷（方案外）**：`agentLoopStream.ts` 收到 `done` 帧后原本继续阻塞等连接关闭；经 BFF 转发时连接可能悬住 ⇒ `run()` 永不 resolve、终稿落不了气泡（E2E 实测：发送后 20s 仅用户气泡）。已改为**收 done 即终止读流**，帧序终态校验不变。
2. **用量未按「分项」渲染真实值**：后端 `token` 帧分项恒 -1（`AgentLoopController.java:544-545`），UI 显示「后端未上报」，符合方案约束，不算未完成。
3. **流式真流被环境阻塞**：本机安全服务不可用，SSE 返回 `GUARDRAIL_FAIL_CLOSED` / `ECOS-AI-429`，故端到端只能验证到「有可追溯终态」，未能观察到 `delta` 逐帧。**这是后端前置项 B-4/B-5，非前端缺陷**；curl 已证实通道确为 SSE 且帧结构正确。
4. **`accentOn` 等不存在的 token** 在实施中按实际主题键（`accentSolidText`）替换，未新增 token。
5. **主壳拆分已补齐（曾登记为未完成，后已整改）**：首次实施时主壳 504 行、拆分件未建；随后按 §6.7 完成拆分，`AIPCopilotDrawer.tsx` 降至 **153 行**。实际拆分件与方案清单有出入，以落地为准：`useCopilotSession`（会话编排）、`useCopilotChat`（承流）、`useDrawerResize`（拖宽）、`useDialogA11y`（可访问性）、`CopilotHeader`、`CopilotStepBanner`、`CopilotContextChips`。方案原列的 `CopilotShell`（职责被主壳自身承担，未单独建文件）与 `CopilotUsageRail`（用量/引用/traceId 改为**消息内渲染**而非右栏，见 §4 右栏方案未采用）属**设计变更**，非遗漏。
6. **`useCopilotChat` 中强制 `json` 分支与 fallback 分支存在少量重复逻辑**（各自组装一次消息），未抽公共构造器；同样登记为可优化项。
7. **错误文案一度硬编码中文（已整改）**：`useCopilotChat.ts` 首版把四类失败文案写成模板字符串字面量，违反「禁止硬编码中文」。已全部改走 i18n（`copilot.err.*` 六键 + 恢复 `copilot.chat.noAnswer/agentFail/gatewayOffline/backendRejected` 四键）。
8. **删孤儿键时误删了 E2E 依赖的文案键（已整改）**：`copilot.chat.{noAnswer,agentFail,gatewayOffline,backendRejected}` 在源码中确无引用（故被判孤儿），但 `ecos-tests/.../copilot-six-states.spec.ts` 仍断言这些**用户可见文案**。删除导致 2 条既有 E2E 变红。教训：**孤儿键判定只看 `src/`，看不到 E2E 对文案的断言**；跨仓门禁需把 `ecos-tests/` 纳入引用面。四键已恢复。
9. **既有 E2E 已适配新通道**：`copilot-six-states.spec.ts` 原只拦截 `/api/v1/agent/copilot/**` 且断言旧 JSON 文案；已补拦 `/api/v1/agent-loop/**`，并把终态断言放宽为「错误码 / traceId / 诊断码 / 旧文案任一」，否则切 SSE 后该用例恒红（**这属于用例随实现演进更新，不是放宽判定**——反向探针「不得出现合成成功结论」原样保留并仍生效）。

### 13.3 门禁结果（如实）

| 门禁 | 结果 |
|---|---|
| `tsc --noEmit` | PASS |
| `no-hardcoded-colors` | 3/3 PASS（修好 HEAD 遗留的 3 个文件回潮） |
| `mobile-reuse` | PASS（首版误用 `window.innerWidth`，已改为相对位移） |
| `navConfig` / `i18n-literal-keys-global` | 17/17 PASS |
| `caseCopilotDatanet.singleSource` | 14/14 PASS |
| 新增 `copilot-drawer-ui.spec.ts` | **6/6 PASS（真跑 :3000 + :8080）** |
| 既有 `copilot-six-states.spec.ts` | **3/3 PASS（适配新通道后真跑）** |
| 既有 API `copilot.spec.ts` + `copilot-kb-deep.spec.ts` | 26/27 PASS；唯一失败 `V-COP-012`（拦截时后端仍回 55 字符 answer）**已在 HEAD 复现**，属既有后端问题 |
| `npm run build` | PASS（vite 2m14s 退出 0、esbuild 67ms 退出 0，产物齐全） |
| `src/__tests__/` 全量 | 8 文件失败，**与 HEAD 完全同名同数**（逐文件 comm 比对，零新增回归；且比 HEAD 少 1 个——`no-hardcoded-colors` 已修） |

**已知既有失败（非本批引入，逐文件与 HEAD 比对确认）**：`api-base-single-source`、`b6BeliefsPipelineRunsSingleSource`、`b6KnowledgeFamilySingleSource`、`b6OntologyFamilySingleSource`、`c1FinalScatterBaseSingleSource`、`gateTraversalTimeout`、`routeManifest`、`urlFamilyDualFormRatchet`；另有 `httpClient.traceId.spec.ts` 2 例（已在 HEAD 复现）。
**另一处环境现象**：连续执行 `npm run build` 时曾出现一次 Node 段错误（Windows），两步单独复跑均退出 0 —— 判定为环境偶发，非代码缺陷。
