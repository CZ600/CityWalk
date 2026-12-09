package com.citywalk.ai.client;

/**
 * 降级模板(docs/06 §3 降级链:LLM 超时/错误率 > 20% → 行程模板 + 静态攻略)。
 * 模板内容由 AgentScope 同款提示词口径预生成,保证降级后体验可接受。
 */
public final class FallbackTemplates {

    private FallbackTemplates() {
    }

    public static String itinerary() {
        return """
                {
                  "source": "fallback-template",
                  "title": "周末半日城市漫步(降级模板)",
                  "items": [
                    {"order": 1, "name": "人民公园", "suggest": "散步与晨间咖啡,约 60 分钟"},
                    {"order": 2, "name": "历史街区", "suggest": "沿主街慢逛,拍照打卡,约 90 分钟"},
                    {"order": 3, "name": "本地小馆", "suggest": "午餐人均 60 元,提前领券", "note": "智能助手暂不可用,以上为热门通用路线,可稍后重试获取个性化行程"}
                  ]
                }
                """;
    }
}
