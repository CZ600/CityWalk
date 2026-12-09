# 压测手册(W2 领券 / W3 附近feed)

目的不是「跑出很高的数字」,是**制造对比证据**:v1 怎么坏的(热点行锁)、v2 好在哪、
W3 缓存前后差多少。每轮压测按本手册执行,数字填进 `RESULTS.md`。

## 0. 环境准备

```bash
# k6(Windows):winget install grafana.k6   或   choco install k6
k6 version

# 基础设施:二选一
# (a) 本机 docker-compose
docker compose up -d mysql redis kafka
# (b) 外部服务器:导出环境变量(见 docs/infra.md)
export MYSQL_HOST=10.x.x.x REDIS_HOST=10.x.x.x KAFKA_BOOTSTRAP=10.x.x.x:9092

# 起应用(先造数:python data/gen_poi.py)
mvn -pl server -am spring-boot:run
```

## 1. 造压测券模板

大库存(避免提前售罄干扰吞吐数据)+ 小 per_user(压单用户重复领取):

```bash
curl -s -X POST http://localhost:8080/v1/coupons/templates -H 'Content-Type: application/json' -d '{
  "poiId": 1, "title": "压测券", "discount": 500, "threshold": 1000,
  "totalStock": 5000000, "perUser": 100,
  "beginAt": "2025-01-01T00:00:00", "endAt": "2030-01-01T00:00:00"
}'
# 记下返回的 templateId,下面用 $TID 表示
```

## 2. v1 基线(先有问题)

```bash
# 以 v1 模式起服务(COUPON_MODE=db)
COUPON_MODE=db mvn -pl server -am spring-boot:run
```

**压测前**在 MySQL 抓行锁基线(另开一个连接):

```sql
SHOW GLOBAL STATUS LIKE 'Innodb_row_lock%';
-- 记下 Innodb_row_lock_waits / Innodb_row_lock_time_avg
```

压测(另开终端):

```bash
k6 run -e BASE=http://localhost:8080 -e TEMPLATE=$TID -e VUS=200 -e DURATION=60s claim.js
```

**压测中**(高并发期间立刻执行,抓现行锁等待):

```sql
-- 热点行锁的直接证据:coupon_template 那一行在排队
SELECT * FROM sys.innodb_lock_waits\G
-- 或:SHOW ENGINE INNODB STATUS\G 的 TRANSACTIONS 段
```

**压测后**再抓一次 `Innodb_row_lock%`,差值 = 本轮锁等待。

## 3. v2 对比(后有方案)

```bash
# 重启服务为 v2(默认 COUPON_MODE=redis),确保 Kafka 在
COUPON_MODE=redis mvn -pl server -am spring-boot:run
k6 run -e BASE=http://localhost:8080 -e TEMPLATE=$TID -e VUS=200 -e DURATION=60s claim.js
```

压测中观察三个面:

```sql
-- 1) DB 行锁(应几乎为 0:请求线程不碰 DB)
SHOW GLOBAL STATUS LIKE 'Innodb_row_lock%';
-- 2) 消费滞后(异步落库的代价,看得见才好讲故事)
--    kafka: kafka-consumer-groups.sh --bootstrap-server $KAFKA --describe --group coupon-persist
-- 3) 最终一致:压测结束 5 分钟后(对账任务跑过),库存两边应一致
SELECT template_id, issued_stock FROM coupon_template WHERE template_id = $TID;
redis-cli GET coupon:stock:$TID
```

## 4. 附近feed(W3 缓存前后)

```bash
k6 run -e BASE=http://localhost:8080 -e VUS=100 -e DURATION=60s nearby.js
```

对比维度:开缓存/关缓存(`citywalk.feed.cache-enabled=false`)各跑一轮,
坐标命中率相同(脚本随机种子固定)。

## 5. 记录

每组数据记入 `RESULTS.md`:QPS、P50/P99、错误数、InnoDB 行锁等待差值、
消费 Lag、库存终态一致性。**数字 + 现场截图/SQL 输出**一起存,面试时才立得住。
