# 07 · 技术栈与工程

## 1. 技术选型

### 1.1 服务端

| 项 | 选型 | 版本策略 | 理由 |
|---|---|---|---|
| 语言 | Java | 21 LTS | 虚拟线程适合 I/O 密集；LTS 保障周期长 |
| 框架 | Spring Boot | 3.5.x | 生态完整，可观测性支持成熟 |
| 微服务 | Spring Cloud | 2025.x | 与 Boot 版本对齐 |
| 网关 | Spring Cloud Gateway | 随 Cloud | 响应式模型适合长连接与高并发转发 |
| 容错 | Resilience4j | 2.x | 熔断、限流、隔离、重试齐备 |
| 注册与配置 | Nacos | 2.4+ | 注册中心与配置中心合一 |
| 数据访问 | MyBatis-Plus | 3.5+ | SQL 可控，便于空间查询与分页优化 |
| 空间计算 | JTS | 1.20 | 几何运算标准实现 |
| 空间数据库 | PostgreSQL + PostGIS | 17 / 3.5 | 空间函数完备 |
| 业务数据库 | MySQL | 8.0 | 分库分表生态成熟 |
| 缓存 | Redis | 7.x Cluster | 集群与 Lua 支持完善 |
| 检索 | Elasticsearch | 8.x | 中文分词与地理检索能力强 |
| 消息 | Kafka | 3.9 | 高吞吐、可回放 |
| 实时计算 | Flink | 1.20 | 实时特征与轨迹处理 |
| OLAP | ClickHouse / Doris | 24.x | 看板与漏斗查询 |
| 向量库 | Milvus | 2.4 | 亿级向量检索 |
| 推理 | Triton / vLLM | 24.x / 0.6+ | 批处理与高吞吐推理 |
| 对象存储 | S3 兼容（OSS / MinIO） | — | 媒体与瓦片 |
| 文档 | SpringDoc OpenAPI | 3.1 | 与 Boot 3 兼容 |
| 迁移 | Flyway | 10.x | 版本化数据库变更 |

### 1.2 客户端

| 端 | 技术 | 说明 |
|---|---|---|
| App | Flutter | 一套代码覆盖双端，地图插件成熟 |
| 小程序 | 原生 + Taro 组件 | 包体积与启动速度优先 |
| H5 / PC | Vue 3 + Vite + TypeScript | 与后台共用组件库 |
| 管理后台 | Vue 3 + Vite + Element Plus | 表格与表单密集 |
| 地图渲染 | MapLibre GL JS / CesiumJS | 二维与三维分离加载 |

### 1.3 平台与工具

| 类别 | 选型 |
|---|---|
| 容器编排 | Kubernetes + Helm + ArgoCD |
| 镜像 | 多阶段构建，Temurin 21 JRE 基础镜像 |
| 可观测 | OpenTelemetry + Prometheus + Grafana + Loki + Tempo |
| AI 观测 | Langfuse |
| 密钥 | Vault |
| CI | GitHub Actions 或 GitLab CI |
| 压测 | k6 |
| 代码质量 | Spotless、ErrorProne、SonarQube、ArchUnit |

### 1.4 版本管理约定

- 所有依赖版本在根 POM 的 `dependencyManagement` 统一声明。
- 子模块不自行指定版本。
- 版本升级通过统一 PR 完成，附回归报告。
- 框架大版本升级需先写 ADR。

---

## 2. 仓库结构

```
citywalk/
├─ pom.xml                        根 POM，统一依赖与插件
├─ platform/                      公共能力
│   ├─ platform-common            返回体、异常、分页、幂等、TraceId
│   ├─ platform-security          资源服务、JWT 解析、权限注解、行级安全
│   ├─ platform-geo               H3 工具、坐标转换、几何序列化
│   └─ platform-test              Testcontainers 基类、ArchUnit 规则
├─ gateway/                       api-gateway
├─ bff/
│   ├─ bff-app
│   ├─ bff-mini
│   ├─ bff-web
│   └─ bff-merchant
├─ services/
│   ├─ user-service
│   ├─ profile-service
│   ├─ poi-service
│   ├─ geo-service
│   ├─ content-service
│   ├─ audit-service
│   ├─ feed-service
│   ├─ search-service
│   ├─ recommend-service
│   ├─ order-service
│   ├─ marketing-service
│   ├─ notify-service
│   ├─ merchant-service
│   ├─ admin-service
│   └─ tile-service
├─ ai/
│   ├─ ai-gateway
│   ├─ agent-service
│   └─ model-serving               Triton 配置与模型仓库
├─ data/
│   ├─ collector                   埋点接入
│   ├─ flink-jobs                  实时特征与轨迹
│   └─ features                    特征定义
├─ ml/
│   ├─ rank                        排序模型训练
│   ├─ vision                      CNN 训练与微调
│   └─ eval                        离线评估与黄金测试集
├─ ui/
│   ├─ app
│   ├─ mini
│   ├─ web
│   └─ admin
└─ deploy/
    ├─ helm/
    ├─ sql/                        Flyway 迁移脚本
    ├─ grafana/                    看板 JSON
    └─ k6/                         压测脚本
```

---

## 3. 模块分层规范

### 3.1 单个服务的内部结构

```
com.citywalk.<service>
├─ api            对外 DTO 与接口定义（可被其他服务依赖）
├─ web            Controller，仅做参数校验与编排
├─ application    用例编排、事务边界
├─ domain         实体、值对象、领域服务、领域事件
├─ infrastructure 仓储实现、外部客户端、消息生产
└─ config         配置与自动装配
```

### 3.2 依赖规则（ArchUnit 强制）

| 规则 | 说明 |
|---|---|
| `web` 可依赖 `application` | 反向不允许 |
| `application` 依赖仓储接口 | 直接依赖实现类不允许 |
| `domain` 不依赖框架注解 | 保持可测试 |
| `infrastructure` 实现仓储与外部调用 | 被 `application` 通过接口使用 |
| `api` 包不依赖内部实现 | 供其他服务引用 |
| 服务之间不共享 `infrastructure` | 跨服务复用走 `platform-*` |

### 3.3 跨服务复用

进入 `platform-*` 的条件：至少两个服务使用，且不含业务语义。

---

## 4. 接口规范

| 项 | 规范 |
|---|---|
| 风格 | REST + JSON，内部高吞吐场景使用 gRPC |
| 版本 | 路径带版本 `/v1/` |
| 命名 | 资源用复数，动作用子资源或动词后缀 |
| 分页 | 游标优先 `cursor` + `limit`，管理后台可用 `page` |
| 错误 | RFC 7807 Problem Details，含 `code`、`message`、`traceId` |
| 时间 | ISO 8601，统一 UTC 存储，按端转换 |
| 金额 | 整数分 |
| 坐标 | GeoJSON，统一 CGCS2000（EPSG:4490），展示层转换 |
| 幂等 | 写接口支持 `Idempotency-Key` |
| 限流 | 响应头返回剩余配额与重置时间 |

### 4.1 统一返回体

```json
{
  "code": "OK",
  "message": "success",
  "data": {},
  "traceId": "3f9a1c2e8b7d4a60"
}
```

错误示例：

```json
{
  "code": "POI_NOT_FOUND",
  "message": "地点不存在或已下线",
  "traceId": "3f9a1c2e8b7d4a60",
  "details": [{"field": "poiId", "reason": "not found"}]
}
```

### 4.2 契约管理

- 服务端由注解生成 OpenAPI 3.1。
- CI 比对基线，出现破坏性变更即失败。
- 前端由 OpenAPI 生成 TypeScript 类型，禁止手写接口类型。
- 内部 gRPC 使用 proto 文件，破坏性变更新增字段号，不复用旧字段号。

---

## 5. 测试策略

| 层级 | 工具 | 覆盖目标 | 运行时机 |
|---|---|---|---|
| 单元测试 | JUnit 5 + AssertJ | 领域逻辑 ≥ 70% | 每次提交 |
| 集成测试 | Testcontainers | 仓储、外部客户端、SQL | 每次提交 |
| 契约测试 | OpenAPI 校验 | 接口签名 | 每次提交 |
| 架构测试 | ArchUnit | 分层规则 | 每次提交 |
| 端到端 | 接口级 E2E | 核心链路 | 每次合并主干 |
| 性能测试 | k6 | 核心接口基线与回归 | 每晚 + 大促前 |
| 混沌测试 | Chaos Mesh | 依赖故障场景 | 每月 |

### 5.1 测试数据

- 使用 Testcontainers 启动真实 PostGIS、Redis、Kafka，避免 mock 与真实行为差异。
- 空间查询场景必须走真实 PostGIS，验证索引与函数行为。
- 时间与随机数通过注入时钟与种子控制。

---

## 6. CI/CD

```
提交 → 编译 → 静态检查 → 单元测试 → 集成测试（Testcontainers）
  → 架构检查 → 契约校验 → 构建镜像 → 漏洞扫描 → 推送镜像
  → 部署预发 → 冒烟测试 → 灰度发布 → 全量
```

| 阶段 | 门禁 |
|---|---|
| 静态检查 | Spotless、ErrorProne 零告警 |
| 单元与集成 | 全部通过，覆盖率不低于基线 |
| 契约 | 无破坏性变更或已升版本 |
| 镜像 | 高危漏洞为 0，生成 SBOM |
| 预发 | 冒烟用例全通过 |
| 灰度 | 错误率与 P99 达标才继续放量 |

---

## 7. 编码规范

| 项 | 约定 |
|---|---|
| 命名 | 类名语义完整，避免 `Manager`、`Util` 泛化命名 |
| 方法长度 | 单个方法 ≤ 50 行，圈复杂度 ≤ 10 |
| 异常 | 领域异常继承统一基类并携带错误码，不吞异常 |
| 日志 | 使用占位符，错误日志带上下文 |
| 事务 | 事务边界放在 `application` 层，远程调用不置于事务内 |
| 分页 | 深分页一律使用游标 |
| SQL | 禁止字符串拼接，表名列名来自白名单，参数化绑定 |
| 时间 | 统一使用 `Instant` 或 `OffsetDateTime` |
| 空值 | 集合返回空集合，不返回 `null` |

---

## 8. 文档

| 文档 | 位置 | 更新时机 |
|---|---|---|
| 架构决策记录 | `docs/adr/` | 每次重大技术决策 |
| 接口文档 | OpenAPI 自动生成 | 随代码 |
| 数据字典 | `docs/data-dictionary.md` | 表结构变更 |
| 埋点字典 | `docs/tracking.md` | 新增事件 |
| 运维手册 | `docs/runbook/` | 每次预案变更 |
| 指标口径 | `docs/metrics.md` | 新增或调整指标 |
