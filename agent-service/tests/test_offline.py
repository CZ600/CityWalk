"""离线单测:不依赖模型 Key、不依赖 Java 服务。

跑法:cd agent-service && pip install -e ".[dev]" && pytest tests/test_offline.py
"""

from __future__ import annotations

import asyncio
import json
import pathlib

import pytest

from app.agents import find_poi_agent
from app.main import _route

GOLDEN = pathlib.Path(__file__).parent / "golden" / "golden_cases.jsonl"


def _cases():
    return [json.loads(line) for line in GOLDEN.read_text(encoding="utf-8").splitlines() if line.strip()]


@pytest.mark.parametrize("case", _cases(), ids=lambda c: c["id"])
def test_route_golden(case):
    """路由是 agent 的第一道正确性防线:错路由直接错答案形态。"""
    assert _route(case["message"]) == case["expect_route"]


def test_extract_json_variants():
    """模型输出常裹 markdown 代码块,提取器必须稳。"""
    assert find_poi_agent._extract_json('{"keyword": "咖啡"}') == {"keyword": "咖啡"}
    assert find_poi_agent._extract_json('```json\n{"keyword": "咖啡"}\n```') == {"keyword": "咖啡"}
    assert find_poi_agent._extract_json("前缀 {\"a\": 1} 后缀") == {"a": 1}
    # 毒丸:坏 JSON 回退空条件,不抛异常
    assert find_poi_agent._extract_json("{broken") == {}


def test_normalize_clamps_and_drops():
    """字段级防御:非法品类清空、半径夹在 [0.5, 10]、垃圾数字回默认。"""
    q = find_poi_agent._normalize({"category": "火锅", "radius_km": 99, "keyword": "x"})
    assert q == {"keyword": "x", "category": "", "radius_km": 10.0}

    q = find_poi_agent._normalize({"category": "咖啡", "radius_km": 0.1})
    assert q["category"] == "咖啡" and q["radius_km"] == 0.5

    q = find_poi_agent._normalize({"radius_km": "abc"})
    assert q["radius_km"] == 3.0


def test_find_poi_without_model_key_uses_default_query(monkeypatch):
    """无 Key 降级:跳过翻译,默认条件检索,服务仍可用(降级思维)。"""
    monkeypatch.setattr(find_poi_agent.settings, "model_api_key", "EMPTY")

    def fake_search(**kwargs):
        assert kwargs["radius_km"] == 3.0
        return {"data": [{"poiId": 1, "name": "测试咖啡"}]}

    monkeypatch.setattr(find_poi_agent.java_tools, "search_poi", fake_search)
    result = asyncio.run(find_poi_agent.run("s1", "随便找个地方", 121.47, 31.23))
    assert result["count"] == 1
    assert result["query"]["radius_km"] == 3.0


def test_find_poi_takes_top10(monkeypatch):
    """工具返回再多,给用户的最多 10 条(输出边界)。"""
    monkeypatch.setattr(find_poi_agent.settings, "model_api_key", "EMPTY")
    monkeypatch.setattr(
        find_poi_agent.java_tools, "search_poi",
        lambda **kw: {"data": [{"poiId": i} for i in range(30)]},
    )
    result = asyncio.run(find_poi_agent.run("s1", "找店", 121.47, 31.23))
    assert result["count"] == 10
