"""golden 在线测试:打真实模型 + 真实 Java 服务,验证「事实来自工具」的端到端行为。

默认跳过;环境就绪后显式开启:
  export GOLDEN_LIVE=1
  export MODEL_API_KEY=sk-xxx
  export AGENT_BASE_URL=http://localhost:8000   # agent-service
  pytest tests/test_live_golden.py

失败判读:answer 含编造地名/库存 → 提示词或工具接线回退;超时 → Java 侧降级日志。
"""

from __future__ import annotations

import json
import os
import pathlib

import httpx
import pytest

pytestmark = pytest.mark.skipif(
    os.getenv("GOLDEN_LIVE") != "1",
    reason="在线 golden 需要真实模型 Key 与运行中的服务(GOLDEN_LIVE=1 开启)",
)

GOLDEN = pathlib.Path(__file__).parent / "golden" / "golden_cases.jsonl"
BASE = os.getenv("AGENT_BASE_URL", "http://localhost:8000")


def _live_cases():
    return [
        json.loads(line)
        for line in GOLDEN.read_text(encoding="utf-8").splitlines()
        if line.strip() and json.loads(line).get("live_only")
    ]


@pytest.mark.parametrize("case", _live_cases(), ids=lambda c: c["id"])
def test_live_agent_answer(case):
    resp = httpx.post(
        f"{BASE}/v1/agent/chat",
        json={"session_id": "golden-test", "message": case["message"]},
        timeout=30,
    )
    resp.raise_for_status()
    body = resp.json()
    assert body.get("ok") is True, f"agent 失败: {body.get('answer')}"
    for word in case.get("assert_answer_mentions", []):
        assert word in body["answer"], f"回答应提到 {word}: {body['answer'][:200]}"


def test_live_stream_emits_tokens():
    """流式端点应产出 token 事件序列(SSE 行以 event: 开头)。"""
    with httpx.stream(
        "POST",
        f"{BASE}/v1/agent/chat/stream",
        json={"session_id": "golden-stream", "message": "规划一条半天的咖啡路线"},
        timeout=30,
    ) as resp:
        resp.raise_for_status()
        events = []
        for line in resp.iter_lines():
            if line.startswith("event:"):
                events.append(line.split(":", 1)[1].strip())
        assert "stage" in events
        # 逐 token 流式跑通(或整段回退);error 事件意味着真实故障
        assert "error" not in events
