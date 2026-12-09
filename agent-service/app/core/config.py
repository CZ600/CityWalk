"""配置:全部走环境变量,与 docker-compose.yml 中的注入保持一致。"""

from __future__ import annotations

import os
from dataclasses import dataclass, field


def _env(key: str, default: str) -> str:
    value = os.getenv(key, default)
    return value if value else default


@dataclass
class Settings:
    # OpenAI 兼容接口(默认 DashScope qwen;换模型只改环境变量)
    model_api_base: str = field(default_factory=lambda: _env(
        "MODEL_API_BASE", "https://dashscope.aliyuncs.com/compatible-mode/v1"))
    model_api_key: str = field(default_factory=lambda: _env("MODEL_API_KEY", "EMPTY"))
    model_name: str = field(default_factory=lambda: _env("MODEL_NAME", "qwen-plus"))

    # Java 单体地址与内部令牌(与 citywalk.internal-token 一致)
    citywalk_api_base: str = field(default_factory=lambda: _env(
        "CITYWALK_API_BASE", "http://localhost:8080"))
    internal_token: str = field(default_factory=lambda: _env("INTERNAL_TOKEN", "dev-internal-token"))

    # 运行约束(docs/05 §5.4):最大步数 / 总超时
    max_agent_steps: int = 6
    total_timeout_s: int = 20


settings = Settings()
