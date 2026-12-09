"""调用 Java 单体内部工具(/internal/tools/**)。

工具即事实来源(ADR-0005):AgentScope 的 Toolkit 会用本文件的
函数签名 + docstring 自动生成 JSON Schema,LLM 据此决定调用,
函数本身不接触数据库,权限由 Java 侧 InternalTokenFilter 收敛为只读。
"""

from __future__ import annotations

import httpx

from app.core.config import settings

_client = httpx.Client(
    base_url=settings.citywalk_api_base,
    headers={"X-Internal-Token": settings.internal_token},
    timeout=5.0,
)


def search_poi(
    keyword: str = "",
    category: str = "",
    lng: float = 121.4737,
    lat: float = 31.2304,
    radius_km: float = 3.0,
    limit: int = 10,
) -> dict:
    """搜索用户周边的地点(POI)。

    Args:
        keyword: 地点名称关键词,可为空
        category: 品类,可选值:咖啡/餐饮/景点/公园/书店/酒吧/购物/亲子
        lng: 用户经度(WGS84)
        lat: 用户纬度(WGS84)
        radius_km: 搜索半径,单位公里,默认 3
        limit: 返回条数上限,默认 10

    Returns:
        含 poiId、name、category、rating、priceAvg、distanceMeters 的地点列表
    """
    resp = _client.get("/internal/tools/poi/search", params={
        "lng": lng, "lat": lat, "radiusKm": radius_km,
        "keyword": keyword or "", "category": category or "", "limit": limit,
    })
    resp.raise_for_status()
    return resp.json()


def get_coupon_stock(template_id: int) -> dict:
    """查询指定券模板的库存与面额。

    Args:
        template_id: 券模板 ID

    Returns:
        含 templateId、title、discount(分)、remaining(剩余份数) 的字典
    """
    resp = _client.get(f"/internal/tools/coupon/{template_id}/stock")
    resp.raise_for_status()
    return resp.json()


def save_itinerary(title: str, poi_ids: str) -> dict:
    """保存生成的行程(写操作,幂等)。

    TODO(W6): Java 侧补 /internal/tools/itinerary/save 后接通。
    """
    return {"saved": False, "reason": "not-implemented-yet", "title": title, "poiIds": poi_ids}
