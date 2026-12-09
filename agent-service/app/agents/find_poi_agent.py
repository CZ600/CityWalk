"""对话找店 Agent(ADR-0005 的极致版):模型只做「自然语言 → 结构化查询」的翻译,
检索由 Java 侧执行——模型输出查询条件,不输出结果,幻觉无从谈起。
"""

from __future__ import annotations

import json
import re
from typing import Any

from agentscope.message import Msg
from agentscope.model import OpenAIChatModel

from app.core.config import settings
from app.tools import java_tools

_model: OpenAIChatModel | None = None

TRANSLATE_PROMPT = """把用户的找店需求翻译成一个 JSON 对象,只输出 JSON,不要解释。
字段:
- keyword: 地点名称关键词,没有则为空字符串
- category: 品类,必须是以下之一或空字符串:咖啡/餐饮/景点/公园/书店/酒吧/购物/亲子
- radius_km: 搜索半径(公里),数字,默认 3
- price_max: 人均价格上限(元),没有则为 0"""

VALID_CATEGORIES = {"咖啡", "餐饮", "景点", "公园", "书店", "酒吧", "购物", "亲子"}


def _get_model() -> OpenAIChatModel:
    global _model
    if _model is None:
        _model = OpenAIChatModel(
            model=settings.model_name,
            api_key=settings.model_api_key,
            client_args={"base_url": settings.model_api_base},
        )
    return _model


def _extract_json(text: str) -> dict:
    """从模型输出中提取第一个 JSON 对象;失败则回退空条件(城市热门兜底)。"""
    match = re.search(r"\{.*\}", text, re.DOTALL)
    if match:
        try:
            return json.loads(match.group(0))
        except json.JSONDecodeError:
            pass
    return {}


def _normalize(query: dict) -> dict:
    category = query.get("category") or ""
    if category not in VALID_CATEGORIES:
        category = ""
    try:
        radius = float(query.get("radius_km") or 3)
    except (TypeError, ValueError):
        radius = 3.0
    return {
        "keyword": str(query.get("keyword") or ""),
        "category": category,
        "radius_km": min(max(radius, 0.5), 10.0),
    }


async def run(session_id: str, message: str, lng: float, lat: float) -> dict:
    # 无模型 Key 时跳过翻译,直接默认条件检索——服务仍可用(降级思维)
    query: dict[str, Any] = {}
    if settings.model_api_key != "EMPTY":
        try:
            model = _get_model()
            reply = await model(messages=[
                Msg("system", TRANSLATE_PROMPT, "system"),
                Msg("user", message, "user", session_id=session_id),
            ])
            query = _normalize(_extract_json(str(reply.content)))
        except Exception:  # noqa: BLE001 - 翻译失败走默认条件
            query = {}
    else:
        query = {"keyword": "", "category": "", "radius_km": 3.0}

    result = java_tools.search_poi(
        keyword=query["keyword"],
        category=query["category"],
        lng=lng,
        lat=lat,
        radius_km=query["radius_km"],
    )
    pois = (result.get("data") or [])[:10]
    return {"query": query, "count": len(pois), "pois": pois}
