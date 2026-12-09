"""行程规划 Agent:ReAct 多步工具编排(AgentScope)。

事实性数据(地点/库存/距离)全部来自工具,模型只做意图理解、约束编排与表达;
查不到的信息明确说不确定,禁止编造(docs/05 §5.5 工程要求)。
"""

from __future__ import annotations

from typing import Any

from agentscope.agent import ReActAgent
from agentscope.formatter import OpenAIChatFormatter
from agentscope.memory import InMemoryMemory
from agentscope.message import Msg
from agentscope.model import OpenAIChatModel
from agentscope.tool import Toolkit

from app.core.config import settings
from app.tools import java_tools

SYS_PROMPT = """你是 CityWalk 的行程规划助手,为用户编排城市漫步行程。

规则(必须遵守):
1. 地点、距离、库存等事实必须来自工具调用结果,禁止编造。
2. 工具查不到的信息,明确说明「暂无数据」,不要猜。
3. 输出简洁的中文行程:分时段列出地点名、顺序、预计耗时与距离依据。
4. 若用户给出预算/人群/半径约束,在行程中体现并说明取舍。
5. 最多调用工具 {max_steps} 次,够用即止。"""

_agent: ReActAgent | None = None


def _build_agent() -> ReActAgent:
    toolkit = Toolkit()
    toolkit.register_tool_function(java_tools.search_poi)
    toolkit.register_tool_function(java_tools.get_coupon_stock)
    toolkit.register_tool_function(java_tools.save_itinerary)

    model = OpenAIChatModel(
        model=settings.model_name,
        api_key=settings.model_api_key,
        client_args={"base_url": settings.model_api_base},
    )
    # max_iters 限制 ReAct 循环步数,与 docs/05 §5.4 运行约束一致
    return ReActAgent(
        name="citywalk_itinerary",
        model=model,
        sys_prompt=SYS_PROMPT.format(max_steps=settings.max_agent_steps),
        memory=InMemoryMemory(),
        formatter=OpenAIChatFormatter(),
        toolkit=toolkit,
        max_iters=settings.max_agent_steps,
    )


def get_agent() -> ReActAgent:
    global _agent
    if _agent is None:
        _agent = _build_agent()
    return _agent


async def run(session_id: str, message: str) -> str:
    """执行一次行程规划。会话记忆由 AgentScope memory 承载(W6 换 Redis 后端)。"""
    agent = get_agent()
    reply: Msg = await agent(Msg("user", message, "user", session_id=session_id))
    content: Any = reply.content
    return content if isinstance(content, str) else str(content)


async def run_stream(session_id: str, message: str):
    """逐 Token 流式执行(AgentScope:agent(msg, streaming=True) 返回异步块序列)。

    兼容策略:旧版本/模型不支持流式时抛 TypeError,退回整段返回——
    接口语义不变(客户端只是少几次 token 事件),服务不因流式能力缺失而失败。
    """
    agent = get_agent()
    try:
        result = await agent(
            Msg("user", message, "user", session_id=session_id),
            streaming=True,
        )
        async for chunk in result:
            text = _chunk_text(chunk)
            if text:
                yield text
        return
    except TypeError:
        pass
    yield await run(session_id, message)


def _chunk_text(chunk: Any) -> str:
    """从流式块里提取文本:兼容 str content / text 属性 / 分片列表三种形态。"""
    for attr in ("content", "text"):
        value = getattr(chunk, attr, None)
        if isinstance(value, str) and value:
            return value
        if isinstance(value, list):
            joined = "".join(
                p.text for p in value if isinstance(getattr(p, "text", None), str)
            )
            if joined:
                return joined
    return ""
