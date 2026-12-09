# ADR-0009 · AI 子系统独立部署:Java 单体 + AgentScope(Python)跨语言架构

- 状态:已采纳
- 日期:2026-11(W1 实施时)

## 背景

智能助手(行程规划、对话找店)需要完整的 Agent 能力:ReAct 循环、工具注册与
Schema 生成、结构化输出、会话记忆、多智能体编排。JVM 侧的 LLM 编排生态
(Spring AI / LangChain4j)在上述抽象的成熟度与迭代速度上均落后于 Python 生态,
且真实工程中 AI 团队与模型工具链以 Python 为主。

## 决策

1. AI 子系统独立为 `agent-service`(Python 3.12 + FastAPI + AgentScope 1.x),
   与 Java 模块化单体并列,共两个部署单元——与 ADR-0001「ai 具备独立伸缩需求,
   独立部署」一致。
2. 职责切分:Java 负责 业务、数据、鉴权、降级;Python 负责 Agent 编排与模型调用。
3. 交互契约:
   - Java → Python:`POST /v1/agent/chat`(SSE 变体 `/chat/stream`),内部令牌鉴权;
   - Python → Java:工具回调走 `/internal/tools/**` 只读接口,由 InternalTokenFilter 保护,
     权限最小化(ADR-0005:事实来自工具,模型无权接触数据库)。
4. 运行约束在两侧双层强制:Python 端 ReAgent max_iters=6,Java 端总超时 20s。
5. 降级链:agent-service 超时/不可用 → Java 侧返回静态行程模板(docs/06 §3)。
6. 行程规划用 ReActAgent 多步编排;对话找店不用 Agent 循环——模型只做
   「自然语言 → 结构化查询」的翻译,检索由 Java 执行。

## 后果

正面:

- Java 侧保持纯净(无 LLM SDK 依赖),业务代码不感知模型细节。
- Agent 能力吃到 Python 生态,多智能体演进(pipeline 编排)有框架支撑。
- 跨语言服务治理本身是工程亮点:SSE 透传、超时、令牌、降级链齐全。

负面:

- 多一个运行时,本地依赖 docker-compose 管理;Python 侧依赖锁与版本对齐
  (agentscope 1.x API 变动需回归黄金测试集)。
- 双向 HTTP(Java→Python 调用,Python→Java 工具回调)排障链路更长,
  靠 traceId 贯穿(W6 补齐 Python 侧透传)。

## 替代方案

| 方案 | 否决原因 |
|---|---|
| Spring AI / LangChain4j 内嵌单体 | Agent 抽象成熟度不足;绑定 JVM 生态,与真实 AI 团队技术栈不符 |
| 全部逻辑放 Python,Java 只做网关 | 业务规则、事务、权限都在 Java,拆出去重复建设 |
| 直接调用模型 API,不用框架 | ReAct 循环、工具 Schema、记忆、结构化输出需要自研,收益为负 |
