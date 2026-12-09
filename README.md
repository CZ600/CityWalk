# CityWalk · 城市探索平台(Java 面试项目)

> 附近 3 公里的真实去处——内容、路线、券。
> **Java 模块化单体 + Python AgentScope 智能助手**,两个部署单元,单机可跑,压测可复现。

## 架构

```
┌──────────────────────────────────────────────────────┐
│  citywalk-server (Java 21 · Spring Boot 3.5 · 单体)  │
│                                                      │
│  module-user    注册登录(手机号哈希查重)             │
│  module-poi     POI + Redis GEO 索引维护             │
│  module-feed    附近召回(GEORADIUS)+ 规则排序 ★    │
│  module-content 发布状态机(CAS)          ★(W4)   │
│  module-coupon  领券:v1 DB直扣 → v2 Lua预扣 ★(W2) │
│  module-ai      AgentScope 客户端 + 模板降级         │
│  platform-common 统一返回/异常/TraceId/ArchUnit 规则 │
└────────────┬──────────────────────┬──────────────────┘
   HTTP+SSE  ▼                      ▼ /internal/tools/**(只读,内部令牌)
┌─────────────────────┐   ┌─────────────────────┐
│ agent-service       │──▶│ Java 内部工具接口    │
│ FastAPI+AgentScope  │   │ poi/search 等       │
│ ReAct 行程规划      │   └─────────────────────┘
│ 翻译式找店          │
└─────────────────────┘
  基础设施:MySQL 8 · Redis 7 · Kafka 3.9 · ES 8(W4)——docker-compose
```

## 模块与面试考点

| 模块 | 实现/演进 | 对应 ADR | 面试高频题 |
|---|---|---|---|
| module-coupon | v1 DB 行扣(反面教材)→ v2 Redis Lua 预扣 + Kafka 异步落库 + 对账 | [ADR-0007](./docs/adr/0007-redis-stock-deduction.md) | 超卖、Lua 原子性、消息不丢不重、热点行 |
| module-feed | Redis GEO 召回 + DB 包围盒兜底;RankService 接口预留 LightGBM | [ADR-0002](./docs/adr/0002-nearby-via-h3.md) / [0003](./docs/adr/0003-ranking-with-lgbm.md) | GEO 原理(geohash→zset)、缓存三件套、距离衰减 |
| module-content | 状态机 CAS;W4 接 Outbox + ES 同步 | [ADR-0006](./docs/adr/0006-outbox-events.md) | 分布式事务选型、幂等消费 |
| module-ai | 跨语言治理:SSE、超时、令牌、降级模板 | [ADR-0009](./docs/adr/0009-agent-service-polyglot.md) | 为什么不用 Spring AI、Agent 幻觉治理 |
| 整体架构 | 模块化单体,拆分触发条件量化 | [ADR-0001](./docs/adr/0001-modular-monolith-first.md) | 什么时候不该用微服务 |

## 快速启动

前置:JDK 21、Maven 3.9+、Python 3.10+。基础设施两条路:**本机 docker-compose**
或**外部服务器**(连接全走环境变量,见 [.env.example](./.env.example) 与
[docs/infra.md](./docs/infra.md),代码零改动)。

```bash
# 1. 起基础设施(二选一)
docker compose up -d                  # (a) 本机: mysql/redis/kafka/agent-service
# docker compose --profile full up -d # (a) 追加 ES(W4 搜索)
export MYSQL_HOST=10.x.x.x REDIS_HOST=10.x.x.x KAFKA_BOOTSTRAP=10.x.x.x:9092 \
  MYSQL_PASSWORD=xxx                  # (b) 外部服务器

# 2. 启动 Java 单体(Flyway 自动建表)
cd citywalk-app
mvn -pl server -am spring-boot:run

# 3. 造 100 万 POI + 重建 Redis GEO 索引
pip install -r ../data/requirements.txt
python ../data/gen_poi.py --count 1000000 --redis \
  --host ${MYSQL_HOST:-localhost} --password ${MYSQL_PASSWORD:-citywalk123} \
  --redis-host ${REDIS_HOST:-localhost}

# 4. 验证
# 附近推荐(默认上海人民广场 3km)
curl 'http://localhost:8080/v1/feed/nearby?lng=121.4737&lat=31.2304&radiusKm=3&limit=5'
# 智能助手(需要 MODEL_API_KEY;未配 key 时自动走模板降级)
curl -X POST http://localhost:8080/v1/ai/chat \
  -H 'Content-Type: application/json' \
  -d '{"message":"周末带娃的半日行程,预算300"}'
# 流式(SSE 逐 token,同参数)
curl -N 'http://localhost:8080/v1/ai/chat/stream?message=规划一条半日咖啡路线'
# 建券模板 → v2 领券(COUPON_MODE=db 可切回 v1 基线)→ 核销
curl -X POST http://localhost:8080/v1/coupons/templates -H 'Content-Type: application/json' \
  -d '{"poiId":1,"title":"满100减20","discount":2000,"threshold":10000,"totalStock":1000}'
curl -X POST http://localhost:8080/v1/coupons/claim -H 'Content-Type: application/json' \
  -d '{"uid":12345,"templateId":<上一步返回的id>}'
```

AgentScope 配置(docker-compose 环境变量):`MODEL_API_BASE`(默认 DashScope 兼容端点)、`MODEL_API_KEY`、`MODEL_NAME`(默认 qwen-plus)。

## 路线图

| 周 | 内容 | 状态 |
|---|---|---|
| W1 | 骨架 + docker-compose + 造数 | ✅ |
| W2 | coupon:v1 基线 → v2 Lua+Kafka+对账(双模式开关) | ✅ 代码+29 单测 |
| W3 | feed:缓存三件套(布隆/单飞/TTL 抖动) | ✅ 代码+16 单测 |
| W4 | content:Outbox 投递器(SKIP LOCKED)+ ES 同步 | ✅ 代码+8 单测 |
| W5 | 压测:k6 前后对比 | ✅ 脚本+手册;⬜ 数据待接入基础设施后跑(见 loadtest/) |
| W6 | agent-service:逐 Token SSE + golden 测试集 | ✅ Java 5 单测 + Python 13 离线 |
| W7 | 测试补齐 + 面试问答清单 | ✅ [docs/interview-qa.md](./docs/interview-qa.md) |

> 测试总账:Java 67 个单测(无需基础设施,`mvn test` 全绿)+ Python 13 个离线测试
> + golden 在线集(`GOLDEN_LIVE=1` 开启)。唯一待办:基础设施(外部服务器/docker)
> 接入后按 [loadtest/README.md](./loadtest/README.md) 跑数,填进 RESULTS.md。

## 设计文档

完整设计(产品→架构→服务→数据→AI→部署→工程→路线)在 [docs/](./docs/)。常用:
[docs/infra.md](./docs/infra.md)(基础设施接入:本机 compose / 外部服务器)、
[docs/interview-qa.md](./docs/interview-qa.md)(面试问答手册,21 题带证据位置)。
ADR 目录含 9 份决策记录:

| 编号 | 决策 |
|---|---|
| 0001 | 起步采用模块化单体,按触发条件拆分 |
| 0002 | 附近召回使用 H3 网格与 Redis 快照 |
| 0003 | 精排使用 LightGBM |
| 0004 | 图片审核使用 CNN 与 Triton |
| 0005 | 大模型承担意图理解,事实来自工具 |
| 0006 | 跨域一致使用 Outbox 与事件驱动 |
| 0007 | 领券库存使用 Redis 原子预扣 |
| 0008 | 高可用按 DAU 分档规划 |
| 0009 | AI 子系统独立部署(Java + AgentScope 跨语言) |

## 仓库结构

```
citywalk/
├─ docker-compose.yml          # mysql redis kafka agent-service (es: --profile full)
├─ .env.example                # 环境变量样例(外部服务器接入)
├─ citywalk-app/               # Java 模块化单体(Maven 多模块)
│   ├─ platform-common/        # 返回体/异常/TraceId/内部令牌/雪花ID/ArchUnit 规则
│   ├─ module-user/  module-poi/  module-content/
│   ├─ module-coupon/          # Lua 预扣 + Kafka 异步落库 + 对账任务
│   ├─ module-feed/            # GEO 召回 + 网格化结果缓存
│   ├─ module-ai/              # SSE 流式管道 + 模板降级
│   └─ server/                 # 聚合启动 + application.yml + Flyway V1 建表
├─ agent-service/              # Python · FastAPI + AgentScope(ReAct + 翻译式)
│   ├─ app/{main,agents,tools,core}
│   └─ tests/                  # 离线单测 + golden 在线测试集
├─ loadtest/                   # k6 脚本 + 压测手册 + 结果模板
├─ data/gen_poi.py             # 百万 POI 造数 + Redis GEO 索引重建
└─ docs/                       # 设计文档 + ADR + infra.md + interview-qa.md
```
