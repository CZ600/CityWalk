# 03 · 服务划分

## 1. 服务全景

```
接入：Ingress / CDN / WAF
网关：api-gateway
编排：bff-app · bff-mini · bff-web · bff-merchant
─────────────────────────────────────────────────────
用户域  user-service · profile-service
地点域  poi-service · geo-service
内容域  content-service · audit-service
分发域  feed-service · search-service · recommend-service
交易域  order-service · marketing-service
支撑域  notify-service · merchant-service · admin-service
能力    ai-gateway · agent-service · model-serving
        tile-service · data-collector
─────────────────────────────────────────────────────
数据  MySQL/TiDB · Redis · ES · Kafka · HBase
      ClickHouse/Doris · OSS · Milvus · 特征平台
```

---

## 2. 领域服务

### 2.1 用户域

| 项 | user-service |
|---|---|
| 职责 | 注册登录、第三方账号绑定、账号状态、注销 |
| 不做 | 兴趣标签计算、画像存储 |
| 存储 | MySQL `user`（按 uid 分 4×16） |
| 依赖 | Redis（会话）、notify（验证码） |
| 接口 | `/v1/users/*`、`/v1/auth/*` |
| 一致性 | 强一致（账号状态） |
| 扩缩 | 3~12 副本，按 QPS |
| SLO | 99.95% / P99 150ms |

| 项 | profile-service |
|---|---|
| 职责 | 兴趣标签、常驻与工作 H3、活跃时段、偏好设置 |
| 不做 | 账号信息、行为明细存储 |
| 存储 | MySQL `user_profile`、Redis 画像缓存（10 min） |
| 依赖 | user-service、Flink 特征 |
| 接口 | `/v1/profiles/{uid}` |
| 一致性 | 最终一致（事件驱动更新） |
| 扩缩 | 3~10 副本 |
| SLO | 99.9% / P99 100ms |

### 2.2 地点域

| 项 | poi-service |
|---|---|
| 职责 | POI 主数据、品类体系、营业时间、门店认领、状态治理 |
| 不做 | 附近召回、路径计算、内容聚合 |
| 存储 | MySQL `poi`（按 city_code 分区）、ES `poi_v1` |
| 依赖 | geo-service（坐标与网格）、merchant-service（认领） |
| 接口 | `/v1/pois/*`、`/v1/categories/*` |
| 一致性 | 强一致写入 + 异步索引同步 |
| 扩缩 | 4~15 副本 |
| SLO | 99.95% / P99 180ms |

| 项 | geo-service |
|---|---|
| 职责 | H3 编解码、坐标转换、附近候选、逆地理、路网规划、点位聚合 |
| 不做 | 业务过滤、内容排序、权限判断 |
| 存储 | Redis（网格快照）、PostgreSQL + PostGIS（网格元数据、行政边界） |
| 依赖 | OSRM / Valhalla（路由） |
| 接口 | `POST /v1/geo/nearby`、`POST /v1/geo/route`、`GET /v1/geo/reverse` |
| 一致性 | 网格快照允许分钟级延迟 |
| 扩缩 | 6~30 副本，内存型，按 QPS |
| SLO | 99.95% / P99 80ms |

**geo-service 内部结构**

| 子模块 | 说明 |
|---|---|
| `h3` | 编解码、k-ring、父子层级聚合 |
| `nearby` | 网格候选读取、去重、半径裁剪 |
| `route` | 多点路径、时间窗、距离矩阵 |
| `aggregate` | 网格聚合与热力计算 |
| `convert` | WGS84 / CGCS2000 / Web Mercator 转换 |

### 2.3 内容域

| 项 | content-service |
|---|---|
| 职责 | 笔记与评价的创建、编辑、状态机、互动计数、媒体关联 |
| 不做 | 图片审核、内容分发、标签抽取 |
| 存储 | MySQL `content`（8×32）、OSS、Redis 详情缓存 |
| 依赖 | audit-service、notify-service |
| 接口 | `/v1/contents/*`、`/v1/comments/*`、`/v1/interactions/*` |
| 一致性 | 内容状态强一致；计数最终一致 |
| 扩缩 | 6~20 副本 |
| SLO | 99.95% / P99 200ms |

**发布状态机**

```
DRAFT → PENDING → AUDITING → ONLINE
                      ├→ REJECTED（可申诉）
                      └→ MANUAL_REVIEW → ONLINE / REJECTED
ONLINE → OFFLINE（作者或运营下线）
```

| 项 | audit-service |
|---|---|
| 职责 | 机器审核（CNN + 词表）、人审队列、申诉处理、违规样本回流 |
| 不做 | 内容存储、用户处罚执行 |
| 存储 | MySQL `audit_task`、Kafka |
| 依赖 | model-serving、content-service |
| 接口 | `/v1/audit/tasks/*`（内部） |
| 一致性 | 任务状态强一致 |
| 扩缩 | 4~16 副本，随审核积压弹性 |
| SLO | 99.9%；机审 P99 300ms，人审 30 分钟内 |

### 2.4 分发域

| 项 | feed-service |
|---|---|
| 职责 | 信息流编排、场景混排、打散规则、已读过滤 |
| 不做 | 模型打分、内容详情返回 |
| 存储 | Redis 流缓存（60s）、MySQL 已读位点 |
| 依赖 | recommend-service、content-service、marketing-service |
| 接口 | `/v1/feeds/{scene}` |
| 一致性 | 允许最终一致 |
| 扩缩 | 6~25 副本 |
| SLO | 99.95% / P99 250ms |

| 项 | search-service |
|---|---|
| 职责 | 关键词检索、建议、纠错、拼音、意图解析、结果重排 |
| 不做 | 内容审核、类目管理 |
| 存储 | ES `poi_v1` / `content_v1`、Redis 热词 |
| 依赖 | geo-service（距离特征）、ai-gateway（查询改写） |
| 接口 | `/v1/search`、`/v1/search/suggest` |
| 一致性 | 索引延迟 < 5s |
| 扩缩 | 4~20 副本 |
| SLO | 99.95% / P99 180ms |

| 项 | recommend-service |
|---|---|
| 职责 | 多路召回、粗排、精排、重排、多样性打散 |
| 不做 | 业务规则判定、内容存储 |
| 存储 | Redis 特征、模型文件 |
| 依赖 | model-serving、特征平台、geo-service |
| 接口 | `POST /v1/recommend/candidates`、`POST /v1/recommend/rank` |
| 一致性 | 特征快照按请求对齐 |
| 扩缩 | 8~40 副本（CPU 密集） |
| SLO | 99.95% / P99 80ms |

### 2.5 交易域

| 项 | order-service |
|---|---|
| 职责 | 券实例生成、领券、核销、退款、对账 |
| 不做 | 券模板设计、活动配置 |
| 存储 | MySQL `order` + `coupon_instance`（8×32，uid 基因）、Redis 库存 |
| 依赖 | marketing-service、notify-service |
| 接口 | `/v1/orders/*`、`/v1/coupons/*` |
| 一致性 | 强一致（状态机 + 幂等键） |
| 扩缩 | 6~20 副本 |
| SLO | 99.99% / P99 350ms |

| 项 | marketing-service |
|---|---|
| 职责 | 券模板、活动配置、投放人群、Banner 与资源位 |
| 不做 | 库存扣减、订单状态 |
| 存储 | MySQL `coupon_template`、`campaign` |
| 依赖 | profile-service（人群圈选） |
| 接口 | `/v1/campaigns/*`、`/v1/coupons/templates/*` |
| 一致性 | 强一致（模板发布） |
| 扩缩 | 3~10 副本 |
| SLO | 99.95% / P99 200ms |

### 2.6 支撑域

| 服务 | 职责 | 主存储 | SLO |
|---|---|---|---|
| `notify-service` | 站内信、推送、订阅消息、模板管理 | MySQL + Kafka | 99.9% |
| `merchant-service` | 门店认领、经营看板、口碑摘要、评价回复 | MySQL + Doris | 99.9% |
| `admin-service` | 运营后台、内容治理、配置与开关下发 | MySQL | 99.9% |

---

## 3. 能力服务

| 服务 | 职责 | 关键设计 | 扩缩 |
|---|---|---|---|
| `api-gateway` | 路由、认证、限流、防爬、灰度、审计埋点 | Redis 令牌桶，按 uid/设备/IP 三维限流 | 4~20 副本 |
| `bff-app` | App 端聚合与字段裁剪 | 并行编排 + 独立线程池 | 4~20 副本 |
| `bff-mini` | 小程序端聚合 | 包体积与请求数优化 | 3~12 副本 |
| `bff-web` | H5 / PC 端聚合 | SEO 友好结构 | 3~8 副本 |
| `bff-merchant` | 商户端聚合 | 数据权限校验 | 2~8 副本 |
| `ai-gateway` | 配额、Token 限流、语义缓存、模型路由、内容安全、成本记账 | 独立于业务网关 | 4~16 副本 |
| `agent-service` | 意图解析、工具编排、RAG、会话记忆 | 状态机 + 最大步数 | 3~20 副本（弹性） |
| `model-serving` | CNN / embedding / LLM 推理 | Triton 动态批处理 + vLLM | GPU 节点池 |
| `tile-service` | 地图瓦片生成与多级缓存 | MVT 生成 + 版本化缓存键 | 4~20 副本 |
| `data-collector` | 埋点接收、校验、投递 Kafka | 无状态、可丢弃非关键事件 | 6~30 副本 |

---

## 4. 依赖关系

```
bff-* ──→ user · poi · content · feed · search · order · marketing
            │      │        │        │       │        │
            │      └──→ geo-service ←──┘        │        │
            │                   ↑               │        │
            └──→ profile ───────┘               │        │
                        ↑                       │        │
                  feed ─┴──→ recommend ──→ model-serving ←── audit
                                 │              ↑
                            feature store    ai-gateway
                                                 ↑
                                          agent-service
```

依赖方向约束：

- 领域服务不依赖 BFF。
- 能力服务不依赖具体业务域，通过入参接收上下文。
- `model-serving` 只被 `recommend`、`audit`、`ai-gateway` 调用。
- `geo-service` 被多个域调用，保持无状态与无业务语义。

---

## 5. 服务拆分节奏

| 阶段 | 形态 | 触发条件 | 拆分动作 |
|---|---|---|---|
| 起步 | 模块化单体：user / poi / content / order 同进程 | DAU < 10 万 | 独立部署 gateway、geo、ai |
| 成长 | 按域拆分，共 8~10 个部署单元 | 单域 QPS > 2 000 或发布冲突 | 拆出 feed、search、recommend |
| 规模 | 20+ 服务 + 数据分片 | 单表 > 2 000 万或跨域事务增多 | 引入分库分表与特征平台 |
| 大型 | 单元化多活 | DAU > 100 万且需机房级容灾 | 按 uid 分片闭环 |

---

## 6. 服务模板规范

每个新服务需具备：

| 项 | 要求 |
|---|---|
| 健康检查 | `/health/live`、`/health/ready`，就绪探针检查下游依赖 |
| 元信息 | `/actuator/info` 输出构建版本、Git commit |
| 统一返回 | `ApiResponse<T>`，错误使用 Problem Details |
| 全链路 | 注入并透传 `traceId`、`uid`、`deviceId` |
| 配置 | Nacos 命名空间隔离，敏感项走 Vault |
| 指标 | 内置 QPS、延迟、错误率、依赖健康四类指标 |
| 降级 | 每个外部依赖提供降级实现与开关 |
| 测试 | 单元测试 + Testcontainers 集成测试 |
| 契约 | OpenAPI 3.1 自动生成，纳入 CI 校验 |
