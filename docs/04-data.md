# 04 · 数据架构

## 1. 存储选型

| 存储 | 承载 | 关键配置 |
|---|---|---|
| MySQL 8 / TiDB | 用户、POI、内容、订单、券 | 一主两从，读写分离，半同步复制 |
| PostgreSQL 17 + PostGIS | 网格元数据、行政边界、地理分析 | GiST 索引，仅服务 geo-service |
| Redis 7 Cluster | 缓存、计数、库存、榜单、会话、附近快照 | 6 主 6 从，`allkeys-lru`，持久化 AOF everysec |
| Elasticsearch 8 | POI 与内容检索、建议 | 3 节点，1 主 1 副，按 city 路由 |
| Kafka 3.9 | 事件总线、埋点、轨迹 | 3 broker，RF=3，`min.insync.replicas=2` |
| HBase / Cassandra | 轨迹明细、行为明细 | 按（实体, 天）分区，TTL 180 天 |
| ClickHouse / Doris | 经营看板、实时大屏、漏斗 | 按天分区，物化视图 |
| OSS + CDN | 图片、视频、瓦片 | 生命周期：30 天标准 → 90 天低频 → 归档 |
| Milvus 2.4 | 内容向量、POI 向量、图搜图 | HNSW / IVF-PQ |
| 特征平台 | 在线（Redis）+ 离线（Hive/Doris） | 同一份特征定义，双向一致性校验 |

### 1.1 为什么需要 PG 和 MySQL 并存

| 系统 | 用途 | 说明 |
|---|---|---|
| MySQL | 业务主库 | 生态成熟，分库分表方案稳定，团队熟悉 |
| PostgreSQL + PostGIS | 地理计算与网格元数据 | 空间函数完备，仅 geo 服务访问，压力可控 |

两者之间只同步少量地理基础数据（行政区、网格统计），业务主数据留在 MySQL。

---

## 2. 核心领域模型

### 2.1 用户

```sql
CREATE TABLE user (
  uid           BIGINT       PRIMARY KEY,
  phone_enc     VARBINARY(64) NOT NULL,
  phone_hash    CHAR(64)     NOT NULL,          -- 唯一索引，用于查重
  nickname      VARCHAR(64),
  avatar_url    VARCHAR(512),
  city_code     CHAR(6),
  channel       VARCHAR(32),                     -- 注册渠道
  status        TINYINT      NOT NULL DEFAULT 1, -- 1 正常 2 冻结 3 注销
  risk_level    TINYINT      NOT NULL DEFAULT 0,
  created_at    DATETIME(3)  NOT NULL,
  last_active_at DATETIME(3),
  KEY idx_phone_hash (phone_hash),
  KEY idx_city_active (city_code, last_active_at)
) ENGINE=InnoDB;

CREATE TABLE user_profile (
  uid              BIGINT PRIMARY KEY,
  tags             JSON,          -- 兴趣、消费力、出行半径
  home_h3          VARCHAR(15),
  work_h3          VARCHAR(15),
  pref_categories  JSON,          -- 品类偏好权重
  active_hours     JSON,          -- 24 维活跃分布
  updated_at       DATETIME(3)
) ENGINE=InnoDB;
```

### 2.2 地点

```sql
CREATE TABLE poi (
  poi_id        BIGINT      PRIMARY KEY,
  name          VARCHAR(128) NOT NULL,
  category_l1   INT         NOT NULL,
  category_l2   INT,
  address       VARCHAR(256),
  city_code     CHAR(6)     NOT NULL,
  lat           DECIMAL(9,6) NOT NULL,
  lng           DECIMAL(9,6) NOT NULL,
  h3_r7         VARCHAR(15) NOT NULL,
  h3_r9         VARCHAR(15) NOT NULL,
  rating        DECIMAL(2,1),
  price_avg     INT,
  open_hours    JSON,
  phone         VARCHAR(32),
  status        TINYINT     NOT NULL DEFAULT 1,  -- 1 营业 2 暂停 3 关闭
  claim_status  TINYINT     NOT NULL DEFAULT 0,  -- 0 未认领 1 已认领
  source        VARCHAR(32),
  updated_at    DATETIME(3),
  KEY idx_h3r7_cat (h3_r7, category_l1, status),
  KEY idx_city_cat (city_code, category_l1, rating),
  UNIQUE KEY uk_name_city (name, city_code, lng, lat)
) ENGINE=InnoDB;
```

H3 列作为冗余索引，附近召回直接按网格取，无需空间函数。

### 2.3 内容

```sql
CREATE TABLE content (
  content_id    BIGINT      PRIMARY KEY,
  author_id     BIGINT      NOT NULL,
  type          TINYINT     NOT NULL,   -- 1 笔记 2 评价 3 路线攻略
  title         VARCHAR(128),
  body          MEDIUMTEXT,
  media         JSON,                   -- [{type,url,w,h,cover}]
  poi_ids       JSON,                   -- 关联地点
  lat           DECIMAL(9,6),
  lng           DECIMAL(9,6),
  h3_r9         VARCHAR(15),
  tags          JSON,
  audit_status  TINYINT     NOT NULL,   -- 0 草稿 1 待审 2 审核中 3 上线 4 驳回 5 下线
  quality_score DECIMAL(4,3),
  created_at    DATETIME(3) NOT NULL,
  updated_at    DATETIME(3),
  deleted       TINYINT     NOT NULL DEFAULT 0,
  KEY idx_author_time (author_id, created_at),
  KEY idx_h3_status (h3_r9, audit_status),
  KEY idx_poi (poi_ids(64))
) ENGINE=InnoDB;

CREATE TABLE content_stat (
  content_id  BIGINT PRIMARY KEY,
  pv          INT NOT NULL DEFAULT 0,
  uv          INT NOT NULL DEFAULT 0,
  like_cnt    INT NOT NULL DEFAULT 0,
  collect_cnt INT NOT NULL DEFAULT 0,
  comment_cnt INT NOT NULL DEFAULT 0,
  updated_at  DATETIME(3)
) ENGINE=InnoDB;
```

`content_stat` 的写入走 Redis 计数 + 定时批量落库，避免高频 `UPDATE` 造成行锁竞争。

### 2.4 交易

```sql
CREATE TABLE coupon_template (
  template_id  BIGINT PRIMARY KEY,
  poi_id       BIGINT NOT NULL,
  title        VARCHAR(128),
  discount     INT,            -- 面额（分）
  threshold    INT,            -- 门槛（分）
  total_stock  INT NOT NULL,
  per_user     INT NOT NULL DEFAULT 1,
  begin_at     DATETIME(3),
  end_at       DATETIME(3),
  status       TINYINT NOT NULL
) ENGINE=InnoDB;

CREATE TABLE coupon_instance (
  coupon_id    BIGINT PRIMARY KEY,
  order_id     BIGINT NOT NULL,
  template_id  BIGINT NOT NULL,
  uid          BIGINT NOT NULL,
  poi_id       BIGINT NOT NULL,
  status       TINYINT NOT NULL,  -- 1 已发放 2 已使用 3 已过期 4 已退款
  verify_code  CHAR(16) NOT NULL,
  expire_at    DATETIME(3),
  verified_at  DATETIME(3),
  UNIQUE KEY uk_verify_code (verify_code),
  KEY idx_uid_status (uid, status)
) ENGINE=InnoDB;

CREATE TABLE `order` (
  order_id     BIGINT PRIMARY KEY,   -- uid 后 4 位 + 雪花序列
  uid          BIGINT NOT NULL,
  template_id  BIGINT NOT NULL,
  poi_id       BIGINT NOT NULL,
  amount       INT NOT NULL,
  status       TINYINT NOT NULL,
  created_at   DATETIME(3) NOT NULL,
  paid_at      DATETIME(3),
  KEY idx_uid_time (uid, created_at)
) ENGINE=InnoDB;
```

### 2.5 审计与任务

```sql
CREATE TABLE audit_task (
  task_id      BIGINT PRIMARY KEY,
  biz_type     TINYINT NOT NULL,   -- 1 内容 2 图片 3 评论 4 商户资质
  biz_id       BIGINT NOT NULL,
  machine_result JSON,
  risk_level   TINYINT,
  status       TINYINT NOT NULL,   -- 1 待机审 2 机审中 3 待人工 4 通过 5 拒绝
  reviewer_id  BIGINT,
  created_at   DATETIME(3),
  finished_at  DATETIME(3),
  KEY idx_status_time (status, created_at)
) ENGINE=InnoDB;
```

---

## 3. 分库分表

| 表 | 分片键 | 规模 | 方式 | 特殊处理 |
|---|---|---|---|---|
| `user` | `uid` | 1 000 万 | 4 库 × 16 表 | 手机号哈希建全局索引表 |
| `user_profile` | `uid` | 1 000 万 | 与 user 同分片 | 同库同表后缀 |
| `content` | `content_id` 哈希 | 5 000 万 | 8 库 × 32 表 | 建 `uid → content_id` 映射表 |
| `content_stat` | `content_id` | 5 000 万 | 与 content 同分片 | 定时批量写 |
| `order` | `order_id` | 1 亿/年 | 8 库 × 32 表 | uid 基因，同用户同库 |
| `coupon_instance` | `order_id` | 1 亿/年 | 与 order 同分片 | 核销按 verify_code 全局索引 |
| `poi` | `city_code` | 2 000 万 | 按城市分区，热点城市独立库 | 跨城市查询走 ES |
| `audit_task` | `task_id` | 1 亿/年 | 按月分表 | 归档到冷存储 |

### 3.1 基因法

订单号构造：

```
order_id = (uid % 10000) << 44 | 时间戳 << 12 | 序列号
```

- 用户查询自己的订单时，根据 uid 直接定位到目标库表，避免全路由。
- 运营按 order_id 查询同样可定位。
- 需要跨用户维度统计时走数仓，不查业务库。

### 3.2 跨分片查询策略

| 场景 | 方案 |
|---|---|
| 用户查自己的内容 | 基因路由直达 |
| 按 POI 查内容 | 走 ES，不查 MySQL |
| 运营全量筛选 | 走数仓 / Doris |
| 对账与核对 | 离线任务，按天全量扫描 |

---

## 4. 缓存策略

| 缓存 | Key 结构 | TTL | 失效方式 | 一致性 |
|---|---|---|---|---|
| 内容详情 | `content:detail:{id}` | 30 min | 主动删除 + 延迟双删 | 最终一致 |
| POI 详情 | `poi:detail:{id}` | 60 min | binlog（Canal）驱动 | 最终一致 |
| 附近候选 | `nearby:{h3r7}:{cat}:{v}` | 5 min | 版本号自然过期 | 分钟级 |
| 信息流 | `feed:{uid}:{scene}` | 60 s | 短 TTL | 秒级 |
| 榜单 | `rank:{city}:{type}` | 30 s | 定时刷新 | 秒级 |
| 库存 | `stock:{templateId}` | 永久 | Redis 为源 | 强一致 |
| 计数 | `cnt:{type}:{id}` | 永久 | 定时批量落库 | 最终一致 |
| 用户画像 | `profile:{uid}` | 10 min | 事件驱动 | 最终一致 |
| 语义缓存 | `sem:{scene}:{vecHash}` | 24 h | 版本号 | 允许偏差 |
| 瓦片 | `mvt:{asset}:{z}/{x}/{y}:{styleVer}` | 24 h | 版本号 | 允许偏差 |

### 4.1 多级缓存

```
端侧（图片、瓦片、接口响应）
  → CDN（媒体、瓦片、静态）
    → 本地 Caffeine（热点 key，容量 1 万，TTL 3s）
      → Redis Cluster
        → 数据源
```

本地缓存只用于极热 key（如首页榜单、热门 POI），TTL 控制在 3 秒以内，避免多实例数据不一致放大。

### 4.2 防护措施

| 问题 | 措施 |
|---|---|
| 缓存穿透 | 空值缓存 60s；参数合法性校验；布隆过滤器拦截非法 ID |
| 缓存击穿 | 同 key 并发使用 `SETNX` 单飞；逻辑过期时间 |
| 缓存雪崩 | TTL 加 ±10% 随机抖动；Redis 故障时按接口优先级限流直读 DB |
| 热点 key | 本地缓存兜底 + key 分片（`hot:{id}:{0..9}`） |
| 大 key | 列表类数据分页存储；单 key 控制在 10 KB 以内 |

### 4.3 Redis 故障处理

| 接口 | 故障时策略 |
|---|---|
| 首页信息流 | 降级榜单，限流 30% |
| 附近召回 | 扩大半径复用旧缓存，无缓存返回热门 |
| 详情页 | 直读 DB，限流 20% |
| 领券 | 熔断，提示稍后重试 |
| 计数 | 丢弃，不影响主流程 |

---

## 5. 数据分层

```
ODS  原始埋点、binlog、第三方回调
 ↓
DWD  明细宽表：曝光、点击、内容、POI、订单
 ↓
DWS  聚合：用户日、内容日、商圈日、品类日
 ↓
ADS  漏斗、留存、榜单、看板、特征回流
 ↓
消费  在线特征（Redis）、离线训练样本、运营报表
```

### 5.1 埋点规范

| 字段 | 说明 |
|---|---|
| `event_id` | 全局唯一，用于去重 |
| `event` | 事件名，如 `feed_expose`、`content_click` |
| `uid` / `device_id` | 用户与设备标识 |
| `scene` | 场景标识，如 `home_feed`、`nearby`、`search` |
| `object_id` / `object_type` | 曝光或点击对象 |
| `position` | 位置序号，用于偏差修正 |
| `session_id` | 会话标识 |
| `ts` | 客户端时间戳 |
| `props` | 扩展属性 JSON |
| `trace_id` | 与后端链路对齐 |

### 5.2 数据质量

| 项 | 规则 |
|---|---|
| 完整性 | 必填字段缺失率 < 0.5% |
| 时效性 | 埋点到可查询延迟 < 5 分钟 |
| 一致性 | 客户端与服务端曝光数偏差 < 2% |
| 唯一性 | `event_id` 重复率 < 0.1% |
| 口径 | 所有指标在指标平台注册，避免同名不同义 |

### 5.3 生命周期

| 数据 | 热 | 温 | 冷 |
|---|---|---|---|
| 内容与订单 | 90 天（MySQL） | 1 年（Doris） | 归档 OSS |
| 埋点明细 | 7 天（Kafka） | 180 天（HBase/DWD） | 归档 |
| 轨迹 | 7 天（Redis 快照） | 180 天（HBase） | 归档 |
| 媒体 | 30 天标准存储 | 90 天低频 | 归档 |
| 审计日志 | 90 天在线 | 3 年归档 | — |

---

## 6. 数据同步

| 链路 | 方式 | 延迟 | 保障 |
|---|---|---|---|
| MySQL → ES | Canal + 批量写入 | < 5s | 位点持久化，失败重投 |
| MySQL → Redis | Canal 删除缓存 | < 1s | 延迟双删兜底 |
| 业务 → Kafka | Outbox 表 + 投递器 | < 1s | 事务内写入，保证不丢 |
| 业务 → 数仓 | Kafka → Flink → DWD | < 5min | 幂等写入，按天重跑 |
| 在线特征 | Flink → Redis | < 1min | 特征版本号 |
| 离线特征 | Hive → Doris | 天级 | 分区覆盖写 |
