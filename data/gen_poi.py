#!/usr/bin/env python3
"""POI 造数脚本:向 MySQL 批量插入 POI,可选同步重建 Redis GEO 索引。

用法:
    python data/gen_poi.py --count 1000000
    python data/gen_poi.py --count 1000000 --redis          # 同时重建 GEO 索引
    python data/gen_poi.py --count 50000 --truncate          # 先清空 poi 表(开发用)

依赖:pip install -r data/requirements.txt
坐标策略:在 5 个城市中心 ±0.09°(约 ±8km)内均匀撒点,保证附近检索有真实数据分布。
"""

from __future__ import annotations

import argparse
import random
import sys
import time

try:
    import pymysql
except ImportError:
    print("缺少 pymysql: pip install -r data/requirements.txt", file=sys.stderr)
    sys.exit(1)

# 城市:code -> (名称, 中心经度, 中心纬度)
CITIES = {
    "310000": ("上海", 121.4737, 31.2304),
    "110000": ("北京", 116.4074, 39.9042),
    "510100": ("成都", 104.0665, 30.5723),
    "440100": ("广州", 113.2644, 23.1302),
    "330100": ("杭州", 120.1551, 30.2741),
}
CITY_WEIGHTS = [0.28, 0.24, 0.18, 0.16, 0.14]  # 一线多、杭州少

# 名称生成:前缀 + 主体 + 后缀,按品类拼装
PREFIX = ["老", "小", "巷子", "转角", "云端", "半山", "河畔", "拾光", "慢拍", "街角",
          "外滩", "梧桐", "石库", "门前", "屋顶", "三两", "浮生", "候鸟", "南门", "北仓"]
CATEGORY_PARTS = {
    "咖啡": ["咖啡", "手冲", "烘焙", "拿铁", "咖啡研究"],
    "餐饮": ["面馆", "小馆", "食舍", "烧腊", "馄饨", "汤馆", "食堂"],
    "景点": ["旧居", "展馆", "美术馆", "天台", "钟楼", "码头"],
    "公园": ["公园", "绿地", "湖畔", "花园"],
    "书店": ["书店", "书屋", "阅读", "旧书"],
    "酒吧": ["酒吧", "小酒馆", "精酿", "清吧"],
    "购物": ["买手店", "市集", "杂货", "器物"],
    "亲子": ["亲子馆", "乐园", "手作", "绘本"],
}
CATEGORY_PRICE = {"咖啡": (25, 60), "餐饮": (30, 120), "景点": (0, 60), "公园": (0, 20),
                  "书店": (0, 40), "酒吧": (60, 150), "购物": (0, 200), "亲子": (40, 150)}
CATEGORIES = list(CATEGORY_PARTS.keys())


def rand_poi(rng: random.Random) -> tuple:
    code = rng.choices(list(CITIES.keys()), weights=CITY_WEIGHTS, k=1)[0]
    _, clng, clat = CITIES[code]
    lng = round(clng + rng.uniform(-0.09, 0.09), 6)  # 约 ±8km
    lat = round(clat + rng.uniform(-0.08, 0.08), 6)
    category = rng.choice(CATEGORIES)
    name = rng.choice(PREFIX) + rng.choice(CATEGORY_PARTS[category])
    rating = round(rng.uniform(3.0, 5.0), 1)
    low, high = CATEGORY_PRICE[category]
    price = rng.randint(low, high) if rng.random() < 0.9 else None
    return (name, category, code, lng, lat, rating, price, 1)


def batch_insert(conn, count: int, batch: int) -> int:
    rng = random.Random(2026)  # 固定种子,数据可复现
    sql = ("INSERT INTO poi (name, category, city_code, lng, lat, rating, price_avg, status) "
           "VALUES (%s, %s, %s, %s, %s, %s, %s, %s)")
    done = 0
    start = time.time()
    while done < count:
        rows = [rand_poi(rng) for _ in range(min(batch, count - done))]
        with conn.cursor() as cur:
            cur.executemany(sql, rows)
        conn.commit()
        done += len(rows)
        if done % (batch * 10) == 0 or done == count:
            rate = done / max(time.time() - start, 0.001)
            print(f"  已插入 {done}/{count}({rate:.0f} 行/秒)", flush=True)
    return done


def rebuild_redis_geo(conn, redis_host="localhost", redis_port=6379, redis_password=None,
                      batch: int = 5000) -> int:
    try:
        import redis
    except ImportError:
        print("缺少 redis-py: pip install -r data/requirements.txt", file=sys.stderr)
        return 0
    r = redis.Redis(host=redis_host, port=redis_port, password=redis_password,
                    decode_responses=True)
    r.delete("poi:geo")
    total = 0
    with conn.cursor(pymysql.cursors.SSCursor) as cur:  # 流式读,百万行不爆内存
        cur.execute("SELECT poi_id, lng, lat FROM poi")
        pipe = r.pipeline(transaction=False)
        buffered = 0
        for poi_id, lng, lat in cur:
            pipe.geoadd("poi:geo", (float(lng), float(lat), str(poi_id)))
            buffered += 1
            if buffered >= batch:
                pipe.execute()
                total += buffered
                buffered = 0
                pipe = r.pipeline(transaction=False)
        if buffered:
            pipe.execute()
            total += buffered
    print(f"  Redis GEO 索引重建完成,共 {total} 条")
    return total


def main() -> None:
    parser = argparse.ArgumentParser(description="CityWalk POI 造数")
    parser.add_argument("--count", type=int, default=1_000_000)
    parser.add_argument("--batch", type=int, default=5000)
    parser.add_argument("--host", default="localhost")
    parser.add_argument("--port", type=int, default=3306)
    parser.add_argument("--user", default="root")
    parser.add_argument("--password", default="citywalk123")
    parser.add_argument("--database", default="citywalk")
    parser.add_argument("--redis", action="store_true", help="插入后重建 Redis GEO 索引")
    parser.add_argument("--redis-host", default="localhost", help="Redis 地址(外部服务器时指定)")
    parser.add_argument("--redis-port", type=int, default=6379)
    parser.add_argument("--redis-password", default=None)
    parser.add_argument("--truncate", action="store_true", help="先清空 poi 表")
    args = parser.parse_args()

    conn = pymysql.connect(host=args.host, port=args.port, user=args.user,
                           password=args.password, database=args.database, charset="utf8mb4")
    try:
        if args.truncate:
            with conn.cursor() as cur:
                cur.execute("TRUNCATE TABLE poi")
            conn.commit()
            print("已清空 poi 表")
        print(f"开始插入 {args.count} 条 POI ...")
        batch_insert(conn, args.count, args.batch)
        if args.redis:
            print("重建 Redis GEO 索引 ...")
            rebuild_redis_geo(conn, redis_host=args.redis_host,
                              redis_port=args.redis_port,
                              redis_password=args.redis_password)
    finally:
        conn.close()
    print("完成。验证:curl 'http://localhost:8080/v1/feed/nearby?lng=121.4737&lat=31.2304'")


if __name__ == "__main__":
    main()
