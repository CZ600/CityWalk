"""agent-service 入口:FastAPI + AgentScope(ADR-0009)。

对外两个端点:
  POST /v1/agent/chat         同步返回(Java module-ai 调用,带模板降级)
  POST /v1/agent/chat/stream  SSE 逐 Token 流式(W6)
"""

from __future__ import annotations

import json
from typing import AsyncIterator

from fastapi import FastAPI
from fastapi.responses import StreamingResponse
from pydantic import BaseModel, Field

from app.agents import find_poi_agent, itinerary_agent

app = FastAPI(title="citywalk-agent-service", version="0.1.0")

# 默认坐标:上海人民广场(演示用;真实请求由端携带定位)
DEFAULT_LNG = 121.4737
DEFAULT_LAT = 31.2304


class ChatRequest(BaseModel):
    session_id: str = Field(default="default")
    message: str
    lng: float = Field(default=DEFAULT_LNG)
    lat: float = Field(default=DEFAULT_LAT)


def _route(message: str) -> str:
    """意图路由:行程类走 ReAct 多步,找店类走「翻译 + 检索」单步。"""
    itinerary_keywords = ("行程", "规划", "路线", "安排", "一天", "半天")
    if any(k in message for k in itinerary_keywords):
        return "itinerary"
    return "find_poi"


async def _handle(req: ChatRequest) -> dict:
    try:
        if _route(req.message) == "itinerary":
            answer = await itinerary_agent.run(req.session_id, req.message)
            return {"ok": True, "agent": "itinerary", "answer": answer}
        data = await find_poi_agent.run(req.session_id, req.message, req.lng, req.lat)
        return {"ok": True, "agent": "find_poi", "answer": "已按你的要求找到以下地点", "data": data}
    except Exception as e:  # noqa: BLE001 - 抛给 Java 侧走模板降级
        return {"ok": False, "agent": "error", "answer": f"助手暂时不可用: {e}"}


def _sse(event: str, data: dict) -> str:
    return f"event: {event}\ndata: {json.dumps(data, ensure_ascii=False, default=str)}\n\n"


@app.get("/health")
def health() -> dict:
    return {"status": "ok", "service": "agent-service"}


@app.post("/v1/agent/chat")
async def chat(req: ChatRequest) -> dict:
    return await _handle(req)


@app.post("/v1/agent/chat/stream")
async def chat_stream(req: ChatRequest) -> StreamingResponse:
    """SSE 流式:行程类逐 token 产出,找店类一次给结果。

    事件协议(与 Java 侧 AiChatController 对齐):
      stage  {stage: started|agent|done}
      token  {text: "..."}          逐 token,仅 itinerary 路径
      result {...}                  完整结果(find_poi 路径)
      error  {ok: false, answer}    异常,Java 侧转静态模板
    """

    async def gen() -> AsyncIterator[str]:
        try:
            yield _sse("stage", {"stage": "started"})
            if _route(req.message) == "itinerary":
                yield _sse("stage", {"stage": "agent", "agent": "itinerary"})
                async for token in itinerary_agent.run_stream(req.session_id, req.message):
                    yield _sse("token", {"text": token})
                yield _sse("stage", {"stage": "done"})
            else:
                data = await find_poi_agent.run(req.session_id, req.message, req.lng, req.lat)
                yield _sse("result", {"ok": True, "agent": "find_poi",
                                      "answer": "已按你的要求找到以下地点", "data": data})
        except Exception as e:  # noqa: BLE001 - 错误也走 SSE 事件,不断流
            yield _sse("error", {"ok": False, "answer": f"助手暂时不可用: {e}"})

    return StreamingResponse(gen(), media_type="text/event-stream")
