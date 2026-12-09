# CityWalk 项目技术要点 · 快速学习版

> **定位**：按当前实现整理的技术要点。每个结论都能在源码里对上号，代码片段直接取自仓库，并标注文件与行号。
>
> **用法**：时间紧，读每节的「一句话」和 8.1 的数字表；系统学习，按 1 到 5 节的顺序读，边读边对照源码；面试前，用「高频问答」、8.2 的追问链和第 9 节自测。被追问最多的三个主题是领券（第 2 节）、附近推荐（第 3 节）和 AI 助手（第 5 节）。
>
> **口径**：全文描述代码当前的行为。实现尚未覆盖的部分，统一写在各节末尾的「追问与演进」和第 9 节。文中的数字全部来自代码、配置与测试报告；性能数据待压测后补充。

## 目录

- [0. 一页看懂项目](#0-一页看懂项目)
- [1. 架构：模块化单体与独立 AI 服务](#1-架构模块化单体与独立-ai-服务)
- [2. 领券：原子预扣、异步落库与对账](#2-领券原子预扣异步落库与对账)
- [3. 附近推荐：GEO 召回、规则排序与缓存保护](#3-附近推荐geo-召回规则排序与缓存保护)
- [4. 内容：状态机 CAS 与 Outbox](#4-内容状态机-cas-与-outbox)
- [5. AI 助手：Java 网关与 Python Agent](#5-ai-助手java-网关与-python-agent)
- [6. 公共层](#6-公共层)
- [7. 工程实践：测试、压测、造数、部署](#7-工程实践测试压测造数部署)
- [8. 速记：数字表与追问链](#8-速记数字表与追问链)
- [9. 已知留白与演进清单](#9-已知留白与演进清单)

## 0. 一页看懂项目

**一句话**：CityWalk 是「附近三公里」的城市探索平台，提供附近推荐、路线规划和到店券。系统由两个部署单元组成：Java 模块化单体承载业务与数据，Python 服务承载大模型编排。

### 0.1 架构

```text
┌─────────────────────────────────────┐   ① /v1/agent/chat（/stream）   ┌─────────────────────────────┐
│ citywalk-server（Java 21）           │ ─────────────────────────────▶ │ agent-service（Python 3.12） │
│ Spring Boot 3.5 · 模块化单体          │ ◀───────────────────────────── │ FastAPI + AgentScope         │
│                                     │   ② /internal/tools/**（只读）  │                             │
│  module-user        注册、用户查询    │                                └──────────────┬──────────────┘
│  module-poi         POI、GEO、详情缓存│                                               │ ③
│  module-feed        附近召回与排序    │                                               ▼
│  module-content     状态机、Outbox    │                                          大模型 API
│  module-coupon      预扣、落库、对账  │                                    （OpenAI 兼容接口）
│  module-ai          AI 网关           │
│  platform-common    公共能力          │
└─────────────────────────────────────┘

  ①② 都携带 X-Internal-Token；② 由 Java 侧过滤器校验
  中间件：MySQL 8 · Redis 7 · Kafka 3.9 · ES 8.15（可选）
```

### 0.2 模块一览

| 模块 | 职责 | 核心实现 |
|---|---|---|
| platform-common | 统一返回体、错误码、全局异常、TraceId、内部令牌过滤器、雪花 ID、地理与哈希工具、分层规则 | `ApiResponse`、`InternalTokenFilter`、`TraceIdFilter`、`IdGenerator`、`ModuleArchRules` |
| module-user | 注册（手机号哈希查重）、用户查询 | `UserService` |
| module-poi | POI 增查、GEO 索引维护、详情缓存、布隆过滤器与重建、包围盒检索 | `PoiService`、`PoiDetailCache`、`RedisBloomFilter`、`BloomWarmupTask` |
| module-feed | 附近召回、规则排序、网格化结果缓存 | `NearbyService`、`NearbyResultCache`、`RuleRankService` |
| module-content | 发布状态机、Outbox 写入与投递、ES 索引同步、搜索兜底 | `ContentService`、`OutboxPublisher`、`ContentEventConsumer` |
| module-coupon | Lua 预扣、Kafka 异步落库、对账、核销 | `CouponService`、`RedisCouponStock`、`CouponPersistence`、`CouponReconcileTask` |
| module-ai | 调用 agent-service：同步与 SSE 流式、超时、模板降级 | `AgentClient`、`AgentStreamProxy`、`AiChatController` |
| server | 聚合启动、配置、Flyway 建表 | `CitywalkApplication`、`application.yml` |
| agent-service | 意图路由、ReAct 行程规划、翻译式找店、工具回调 | `main.py`、`itinerary_agent.py`、`find_poi_agent.py`、`java_tools.py` |

### 0.3 四条主链路

| 链路 | 路径 | 对应章节 |
|---|---|---|
| 领券 | 读模板 → Lua 原子预扣 → 发 Kafka（同步等确认）→ 消费者落库；每 5 分钟对账 | 2 |
| 附近推荐 | 网格化结果缓存 → Redis GEO 召回 → 批量取详情 → 规则排序；GEO 不可用时走数据库包围盒 | 3 |
| 内容发布 | 状态机校验 → 条件更新 → 同事务写 Outbox → 投递器搬运到 Kafka → 消费者写 ES | 4 |
| AI 助手 | Java 网关 → Python 路由 → ReAct 或翻译式 → 工具回调 Java 只读接口 → SSE 流式返回 | 5 |

### 0.4 决策记录索引

| ADR | 决策 | 落地情况 |
|---|---|---|
| 0001 | 起步采用模块化单体，按触发条件拆分 | 已落地：Maven 多模块加分层规则 |
| 0002 | 附近召回使用 H3 网格与 Redis 快照 | 当前实现为 Redis GEO 召回加数据库包围盒兜底；H3 面向更大的数据规模 |
| 0003 | 精排使用 LightGBM | 排序收敛在接口后面，当前实现为规则排序 |
| 0004 | 图片审核使用 CNN 与 Triton | 未实现 |
| 0005 | 大模型承担意图理解，事实来自工具 | 已落地：只读工具接口加翻译式找店 |
| 0006 | 跨域一致使用 Outbox 与事件驱动 | 已落地：内容模块 |
| 0007 | 领券库存使用 Redis 原子预扣 | 已落地 |
| 0008 | 高可用按 DAU 分档规划 | 规划文档 |
| 0009 | AI 子系统独立部署 | 已落地 |

## 1. 架构：模块化单体与独立 AI 服务

**一句话**：业务放在一个 Java 进程里按模块切分，AI 编排独立成 Python 服务；模块边界靠 Maven 依赖和分层规则固定，拆分条件提前量化。

### 1.1 模块划分与依赖方向

父 POM 聚合 8 个模块：一个公共层、六个业务模块、一个启动模块。

**源码** · [pom.xml L14-L23](../citywalk-app/pom.xml#L14-L23)

```xml
  <modules>
    <module>platform-common</module>
    <module>module-user</module>
    <module>module-poi</module>
    <module>module-content</module>
    <module>module-coupon</module>
    <module>module-feed</module>
    <module>module-ai</module>
    <module>server</module>
  </modules>
```

依赖方向只有四条：

| 依赖方 | 被依赖方 | 说明 |
|---|---|---|
| 六个业务模块 | platform-common | 返回体、异常、ID、过滤器、分层规则 |
| module-feed | module-poi | 复用 POI 服务与实体，经由对方的 service 与 domain 包 |
| server | 全部模块 | 聚合启动，是唯一的部署单元 |
| module-coupon、module-content、module-ai | 仅 platform-common | 券与内容自包含；AI 模块只通过 HTTP 访问 Python 服务 |

feed 对 poi 的依赖在 POM 里写明了用途：

**源码** · [pom.xml L22-L27](../citywalk-app/module-feed/pom.xml#L22-L27)

```xml
    <!-- 复用 POI 服务与实体:模块间仅通过 service/domain 交互,不碰对方 mapper -->
    <dependency>
      <groupId>com.citywalk</groupId>
      <artifactId>module-poi</artifactId>
    </dependency>
    <dependency>
```

### 1.2 分层规则

公共层定义了三条规则，供各模块的 ArchUnit 测试复用：

**源码** · [ModuleArchRules.java L16-L30](../citywalk-app/platform-common/src/main/java/com/citywalk/platform/common/arch/ModuleArchRules.java#L16-L30)

```java
    /** domain 不得反向依赖 web / mapper(保持领域核心可独立测试) */
    public static final ArchRule DOMAIN_NOT_DEPEND_ON_WEB_OR_MAPPER =
            noClasses().that().resideInAPackage("..domain..")
                    .should().dependOnClassesThat()
                    .resideInAnyPackage("..web..", "..mapper..");

    /** web 层不得直接访问 mapper,必须经过 service */
    public static final ArchRule WEB_NOT_ACCESS_MAPPER =
            noClasses().that().resideInAPackage("..web..")
                    .should().dependOnClassesThat().resideInAPackage("..mapper..");

    /** service 不得依赖 web 层 */
    public static final ArchRule SERVICE_NOT_DEPEND_ON_WEB =
            noClasses().that().resideInAPackage("..service..")
                    .should().dependOnClassesThat().resideInAnyPackage("..web..");
```

三条规则各自的约束：

| 规则 | 约束 | 目的 |
|---|---|---|
| 领域层独立 | `domain` 包的类不依赖 `web` 与 `mapper` | 领域逻辑可以脱离框架单独测试 |
| 控制器经由服务层 | `web` 包的类不依赖 `mapper` 包 | 数据访问统一经过 service，事务边界清楚 |
| 服务层独立于入口 | `service` 包的类不依赖 `web` 包 | 业务逻辑不反向依赖入口层 |

user 模块的测试类演示了用法：`@AnalyzeClasses` 把分析范围限定在 `com.citywalk.user`，三条规则各对应一个 `@ArchTest`。

**源码** · [UserModuleArchTest.java L12-L23](../citywalk-app/module-user/src/test/java/com/citywalk/user/UserModuleArchTest.java#L12-L23)

```java
@AnalyzeClasses(packages = "com.citywalk.user")
class UserModuleArchTest {

    @ArchTest
    static final ArchRule domainNotDependOnWebOrMapper = ModuleArchRules.DOMAIN_NOT_DEPEND_ON_WEB_OR_MAPPER;

    @ArchTest
    static final ArchRule webNotAccessMapper = ModuleArchRules.WEB_NOT_ACCESS_MAPPER;

    @ArchTest
    static final ArchRule serviceNotDependOnWeb = ModuleArchRules.SERVICE_NOT_DEPEND_ON_WEB;
}
```

**现状**：规则定义在公共层，目前在 user 模块生效。poi、feed、content、coupon 四个模块的 POM 已引入 `archunit-junit5` 测试依赖，测试类待补；module-ai 尚未引入该依赖。

### 1.3 拆分触发条件

模块边界就是未来的切割线。ADR-0001 把拆分条件写成可观测的指标：

| 触发条件 | 动作 |
|---|---|
| 单域 QPS 超过 2000 | 该域独立部署 |
| 单域发布节奏与其他域频繁冲突 | 该域独立部署 |
| 单表数据量超过 2000 万行 | 引入分库分表 |
| 某域需要独立的伸缩策略（CPU、内存、GPU） | 该域独立部署 |

领券模块有独立的状态（Redis 预扣、Kafka 落库）和明显的峰值特征，是流量上来后最先满足拆分条件的模块。订单号里的用户基因（见 2.9）为拆分后的数据路由做了准备。

### 1.4 两个部署单元之间的契约

| 方向 | 接口 | 鉴权 | 约束 |
|---|---|---|---|
| Java → Python | `POST /v1/agent/chat`、`POST /v1/agent/chat/stream`（SSE） | 请求头 `X-Internal-Token`（Python 入口的校验见 5.8） | 同步调用总超时 20 秒；流式事件间隔超时 10 秒 |
| Python → Java | `GET /internal/tools/poi/search`、`/internal/tools/poi/{poiId}`、`/internal/tools/coupon/{templateId}/stock` | 同一请求头，由 Java 过滤器校验 | 只读；HTTP 超时 5 秒 |

Java 侧的保护落在一个 Servlet 过滤器上，只拦截 `/internal/` 前缀的请求：

**源码** · [InternalTokenFilter.java L31-L49](../citywalk-app/platform-common/src/main/java/com/citywalk/platform/common/web/InternalTokenFilter.java#L31-L49)

```java
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String token = request.getHeader("X-Internal-Token");
        if (!internalToken.equals(token)) {
            log.warn("internal 接口鉴权失败 path={}", request.getRequestURI());
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding("UTF-8");
            response.getWriter().write("{\"code\":\"UNAUTHORIZED\",\"message\":\"invalid internal token\"}");
            return;
        }
        chain.doFilter(request, response);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/internal/");
    }
```

**讲解**

- 过滤器注册为 Spring Bean，`@Order(2)`，排在 TraceId 过滤器之后。
- `shouldNotFilter` 让其余路径直接放行，公共接口零开销。
- 令牌比对失败时返回 401 与一段 JSON，请求到不了控制器。
- 工具接口只暴露查询能力：POI 搜索与详情、券模板库存。模型因此拿不到任何写入口径。

### 1.5 TraceId

**一句话**：每个请求带一个贯穿日志与响应的追踪号，在服务内可以按它把一次请求的全部日志串起来。

**源码** · [TraceIdFilter.java L27-L40](../citywalk-app/platform-common/src/main/java/com/citywalk/platform/common/web/TraceIdFilter.java#L27-L40)

```java
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String traceId = request.getHeader(TRACE_HEADER);
        if (traceId == null || traceId.isBlank()) {
            traceId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        }
        MDC.put(MDC_KEY, traceId);
        response.setHeader(TRACE_HEADER, traceId);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_KEY);
        }
    }
```

日志格式用 `%X{traceId}` 取 MDC 的值，每一行日志都带追踪号：

**源码** · [application.yml L77-L81](../citywalk-app/server/src/main/resources/application.yml#L77-L81)

```yaml
logging:
  level:
    com.citywalk: INFO
  pattern:
    console: "%d{HH:mm:ss.SSS} [%thread] %-5level [%X{traceId}] %logger{36} - %msg%n"
```

**讲解**

- 上游带了 `X-Trace-Id` 就透传，否则生成 16 位十六进制串。
- 值写入 MDC 与响应头，请求结束时清理，线程复用不会串号。

### 1.6 高频问答

| 问题 | 回答要点 | 证据 |
|---|---|---|
| 为什么用模块化单体？ | 验证期各域数据关联紧密，同进程内本地事务就能保证一致性；模块边界用 Maven 依赖和分层规则固定，拆分条件写成量化指标，达到后再切割 | 1.1–1.3，ADR-0001 |
| 模块之间怎么保持边界？ | 跨模块只经由对方的 service 与 domain，例如 feed 依赖 poi 的服务类；三条分层规则在公共层定义，由 ArchUnit 测试执行 | 1.2 |
| 为什么 AI 独立成 Python 服务？ | Agent 生态（ReAct 循环、工具 Schema 自动生成、流式）在 Python 更成熟；模型属于不稳定依赖，独立部署单元配合令牌、超时、模板降级把故障半径限制在 AI 链路内；Java 侧无需引入任何模型 SDK | 第 5 节，ADR-0009 |
| 内部接口怎么防护？ | `/internal/**` 由过滤器校验内部令牌，只开放只读接口，权限最小化 | 1.4 |
| 什么时候拆服务？ | 单域 QPS 超 2000、单表超 2000 万行、需要独立伸缩，满足其一即拆，沿现有模块边界切割 | 1.3 |
| TraceId 怎么实现？ | 过滤器写入 MDC 并回写响应头，日志 pattern 输出；这是链路追踪的最小实现 | 1.5 |

### 1.7 追问与演进

- **架构测试的覆盖面**：目前只有 user 模块有测试类。补齐方式很直接，各模块复制同样的测试类并改掉 `@AnalyzeClasses` 的包名。
- **令牌校验的完整性**：Java 侧过滤器已经生效；Python 入口的校验待补（见 5.8）。比对用的是 `String.equals`，生产环境可以换成常量时间比较，并支持令牌轮转。
- **跨服务追踪**：Java 与 Python 之间尚未透传 TraceId。补法是 Java 客户端转发请求头、Python 工具层回传同一个头。
- **横向扩容的前提**：自研的 ID 生成器没有机器位（见 6.3），多实例部署前需要补上。

## 2. 领券：原子预扣、异步落库与对账

**一句话**：库存判断与扣减收在一段 Redis Lua 脚本里原子完成，订单经 Kafka 异步落库，后台定时对账，三个环节各配了降级。

### 2.1 全链路

```text
POST /v1/coupons/claim  {uid, templateId}
  │
  ├─ ① 按主键读模板，校验活动时间窗                          MySQL
  ├─ ② Lua 脚本：限领判断 → 库存判断 → 扣减                   Redis（原子）
  ├─ ③ 生成订单号（高位带 uid 基因）
  ├─ ④ 发消息到 coupon-claimed，同步等待确认（≤ 3 秒）         Kafka
  │      ├─ 成功：返回订单号
  │      │     消费者异步落库：订单 + 券实例 + 回写已发放数       MySQL（一个事务）
  │      └─ 失败：当前请求线程同步落库后返回
  └─ Redis 不可用：自动改走数据库扣减路径（行锁保证正确）

后台：每 5 分钟对账，核对 Redis 剩余与数据库剩余
```

### 2.2 Lua 原子预扣

**一句话**：限领判断、库存判断、扣减三件事在同一段脚本里完成；Redis 单线程执行命令，脚本运行期间其他客户端的命令插不进来。

**源码** · [coupon_claim.lua L1-L34](../citywalk-app/module-coupon/src/main/resources/lua/coupon_claim.lua#L1-L34)

```lua
-- 券预扣 Lua 脚本(ADR-0007 v2):库存扣减 + 每人限领判断,一个脚本原子完成。
-- 面试点:两条 GET/DECR 命令分开执行的话,并发下会超发;Lua 在 Redis 内单线程执行,
-- 天然串行,这是「把竞态压到单点」的标准做法。
--
-- KEYS[1] 库存    coupon:stock:{templateId}
-- KEYS[2] 领取名单 coupon:claimants:{templateId}(SET,供对账任务核对)
-- KEYS[3] 用户计数 coupon:ucnt:{templateId}:{uid}
-- ARGV[1] per_user 每人限领
-- ARGV[2] uid
--
-- 返回值:>=0 成功(返回扣减后剩余库存);-1 售罄;-2 超出限领;-3 库存未预热
local stock = redis.call('GET', KEYS[1])
if not stock then
    return -3
end

-- 先记用户领取数:失败路径要回滚,保证脚本无副作用残留
local cnt = redis.call('INCR', KEYS[3])
if cnt == 1 then
    redis.call('EXPIRE', KEYS[3], 604800) -- 7 天,长于任何活动周期
end
if cnt > tonumber(ARGV[1]) then
    redis.call('DECR', KEYS[3])
    return -2
end

if tonumber(stock) <= 0 then
    redis.call('DECR', KEYS[3])
    return -1
end

redis.call('DECR', KEYS[1])
redis.call('SADD', KEYS[2], ARGV[2])
return tonumber(stock) - 1
```

**讲解**

- **三把 key**：库存是一个整数串，领取名单是一个 Set，单用户领取数是一个带 7 天过期的整数串。
- **执行顺序**：先取库存，key 不存在返回 `-3`（尚未预热）；给用户领取数加一；超过限领就把计数减一并返回 `-2`；库存已售罄同样回滚计数并返回 `-1`；全部通过才扣库存、登记名单，返回扣减后的剩余。
- **回滚写在脚本里**：Redis 不会撤销脚本已经执行的写命令，所以每个失败分支都要把加过的计数手动减回去，失败的请求不留副作用。
- **库存值只读一次**：脚本开头读到的值在整个脚本内始终有效，因为期间没有其他命令能修改它。

几种常见做法的特点对照，面试常被要求逐个说明：

| 做法 | 特点 | 在秒杀场景下的表现 |
|---|---|---|
| 两条独立命令 | 判断与扣减是两次往返 | 两次之间可以插入其他客户端的命令 |
| `MULTI/EXEC` | 命令入队后整体执行 | 入队阶段拿不到中间结果，写不出「库存不足就不扣」的分支 |
| `WATCH` 乐观锁 | 提交时校验是否被改过，冲突则重试 | 高冲突下重试率高，重试会放大流量 |
| 分布式锁 | 临界区可以包含任意多的操作 | 附带锁续期与释放归属的问题，锁的等待时间叠在每次请求上 |
| Lua 脚本 | 判断与执行在一次执行内完成，可以依据中间结果分支 | 临界区只有几次内存操作，当前实现 |

### 2.3 Java 侧调用与结果映射

**一句话**：Java 把脚本的整数返回码翻译成五种结果，任何 Redis 异常都收敛成 `FAILED`，由上层决定降级。

**源码** · [RedisCouponStock.java L48-L70](../citywalk-app/module-coupon/src/main/java/com/citywalk/coupon/service/RedisCouponStock.java#L48-L70)

```java
    /** 原子预扣一次;perUser 为模板限领数 */
    public ClaimResult tryClaim(long templateId, long uid, int perUser) {
        try {
            Long r = redis.execute(CLAIM_SCRIPT,
                    List.of(stockKey(templateId), claimantsKey(templateId), ucntKey(templateId, uid)),
                    String.valueOf(perUser), String.valueOf(uid));
            if (r == null) {
                return ClaimResult.FAILED;
            }
            if (r >= 0) {
                return ClaimResult.OK;
            }
            return switch (r.intValue()) {
                case CODE_SOLD_OUT -> ClaimResult.SOLD_OUT;
                case CODE_OVER_LIMIT -> ClaimResult.OVER_LIMIT;
                case CODE_NOT_WARMED -> ClaimResult.NOT_WARMED;
                default -> ClaimResult.FAILED;
            };
        } catch (Exception e) {
            log.warn("Redis 预扣异常 template={} uid={}: {}", templateId, uid, e.getMessage());
            return ClaimResult.FAILED;
        }
    }
```

三把 key 在调用前拼好。库存与名单按模板隔离，用户计数再按用户隔离：

**源码** · [RedisCouponStock.java L109-L119](../citywalk-app/module-coupon/src/main/java/com/citywalk/coupon/service/RedisCouponStock.java#L109-L119)

```java
    static String stockKey(long templateId) {
        return "coupon:stock:" + templateId;
    }

    static String claimantsKey(long templateId) {
        return "coupon:claimants:" + templateId;
    }

    static String ucntKey(long templateId, long uid) {
        return "coupon:ucnt:" + templateId + ":" + uid;
    }
```

预热用 `SETNX`，并发的多次预热只有第一次写入生效，之后的预热不会覆盖已经扣减过的库存值：

**源码** · [RedisCouponStock.java L72-L85](../citywalk-app/module-coupon/src/main/java/com/citywalk/coupon/service/RedisCouponStock.java#L72-L85)

```java
    /** 预热:用 DB 剩余库存初始化。SETNX 语义,并发预热不覆盖已扣减的值 */
    public boolean warmup(long templateId, long remaining) {
        try {
            boolean first = Boolean.TRUE.equals(
                    redis.opsForValue().setIfAbsent(stockKey(templateId), String.valueOf(remaining)));
            if (!first) {
                log.debug("库存 key 已存在,跳过预热 template={}", templateId);
            }
            return true;
        } catch (Exception e) {
            log.warn("库存预热失败 template={}: {}", templateId, e.getMessage());
            return false;
        }
    }
```

### 2.4 主流程与降级

**一句话**：入口方法先做公共校验，再按配置选择预扣路径；业务结果直接返回，技术故障自动切换到数据库扣减路径。

**源码** · [CouponService.java L94-L110](../citywalk-app/module-coupon/src/main/java/com/citywalk/coupon/service/CouponService.java#L94-L110)

```java
    /** 领券入口:公共校验后按 mode 分流;v2 基础设施故障自动降级 v1 */
    public long claim(long uid, long templateId) {
        CouponTemplateEntity template = getTemplate(templateId);
        checkTimeWindow(template);

        if ("redis".equals(props.mode())) {
            try {
                return claimV2(template, uid);
            } catch (BizException e) {
                throw e; // 售罄/超限是业务结果,不是故障,不降级
            } catch (Exception e) {
                log.warn("v2 不可用,降级 v1 DB 直扣 template={}: {}", templateId, e.getMessage());
            }
        }
        // 经注入的 Bean 调用才走事务代理;写成本类内部方法会让 v1 的事务失效
        return persistence.claimV1(template, uid);
    }
```

**源码** · [CouponService.java L112-L143](../citywalk-app/module-coupon/src/main/java/com/citywalk/coupon/service/CouponService.java#L112-L143)

```java
    /**
     * v2:Redis Lua 预扣 + Kafka 异步落库。
     * 请求线程的写操作只有 Redis(单线程串行,无行锁)——QPS 提升的来源。
     */
    private long claimV2(CouponTemplateEntity template, long uid) {
        long templateId = template.getTemplateId();
        RedisCouponStock.ClaimResult r = redisStock.tryClaim(
                templateId, uid, template.getPerUser());
        if (r == RedisCouponStock.ClaimResult.NOT_WARMED) {
            // 首次访问/对账前 key 缺失:用 DB 值预热后重试一次
            redisStock.warmup(templateId, template.getTotalStock() - template.getIssuedStock());
            r = redisStock.tryClaim(templateId, uid, template.getPerUser());
        }
        switch (r) {
            case SOLD_OUT -> throw new BizException("已抢完");
            case OVER_LIMIT -> throw new BizException("超出每人限领数量");
            case FAILED -> throw new IllegalStateException("redis unavailable");
            default -> { /* OK,继续 */ }
        }

        // 订单号埋 uid 基因:分库分表的路由键从第一天就存在(docs/04 §3.1)
        long orderId = IdGenerator.nextOrderId(uid);
        CouponClaimedMessage msg = toMessage(template, uid, orderId);

        CouponClaimProducer producer = producerProvider.getIfAvailable();
        if (producer == null || !producer.send(msg)) {
            // Kafka 不可用:同步落库兜底。不丢单优先于极限吞吐。
            persistence.persistClaimed(msg);
        }
        log.debug("v2 领券 uid={} template={} orderId={}", uid, templateId, orderId);
        return orderId;
    }
```

**讲解**

- **公共前置**：按主键读模板并校验活动时间窗，两种路径共用。
- **模式开关**：`citywalk.coupon.mode` 默认 `redis`；设为 `db` 时全程走数据库扣减路径，供同条件对比压测使用。
- **异常分流**：业务异常代表业务结果（已抢完、超出限领），原样抛给调用方；其余异常代表技术故障，记一条日志后改走数据库扣减。
- **未预热**：库存 key 不存在时用数据库的剩余库存预热，再重试一次。
- **落库兜底**：生产者不可用或发送失败时，在当前请求线程同步落库，用户当场拿到确定的结果。

### 2.5 生产者同步确认

**一句话**：发送后同步等待 broker 的确认，拿到结果才决定返回还是同步落库。

**源码** · [CouponClaimProducer.java L39-L54](../citywalk-app/module-coupon/src/main/java/com/citywalk/coupon/messaging/CouponClaimProducer.java#L39-L54)

```java
    /** @return true=已进 Kafka;false=发送失败,调用方需同步落库兜底 */
    public boolean send(CouponClaimedMessage msg) {
        try {
            String payload = objectMapper.writeValueAsString(msg);
            kafka.send(props.topic(), String.valueOf(msg.orderId()), payload)
                    .get(props.producerTimeoutMs(), TimeUnit.MILLISECONDS);
            return true;
        } catch (JsonProcessingException e) {
            // 序列化失败是代码 bug,不重试,直接兜底落库
            log.error("领券事件序列化失败 orderId={}", msg.orderId(), e);
            return false;
        } catch (Exception e) {
            log.warn("Kafka 发送失败,转同步落库 orderId={}: {}", msg.orderId(), e.getMessage());
            return false;
        }
    }
```

Kafka 的配置：

**源码** · [application.yml L22-L32](../citywalk-app/server/src/main/resources/application.yml#L22-L32)

```yaml
  kafka:
    bootstrap-servers: ${KAFKA_BOOTSTRAP:localhost:9092}
    producer:
      key-serializer: org.apache.kafka.common.serialization.StringSerializer
      value-serializer: org.apache.kafka.common.serialization.StringSerializer
      acks: all
    consumer:
      group-id: citywalk
      auto-offset-reset: earliest
      key-deserializer: org.apache.kafka.common.serialization.StringDeserializer
      value-deserializer: org.apache.kafka.common.serialization.StringDeserializer
```

**讲解**

- `send(...).get(timeout)` 把异步发送变成有明确结果的调用：成功返回 `true`，序列化失败与发送异常都返回 `false`。
- 消息 key 取订单号，同一订单的消息进入同一分区，消费侧看到的是有序到达。
- producer 配置 `acks: all`，等待全部同步副本确认后才算成功。

### 2.6 异步落库与幂等

**一句话**：消费者把一笔预扣结果写成订单、券实例和已发放数三笔写入，在同一个事务里提交；重复消息在插入订单时撞主键，捕获后直接确认。

**源码** · [CouponPersistence.java L61-L70](../citywalk-app/module-coupon/src/main/java/com/citywalk/coupon/service/CouponPersistence.java#L61-L70)

```java
    /** 落一笔已预扣的券:订单 + 券实例 + 模板回写,单事务。重复消息抛 DuplicateKeyException */
    @Transactional
    public void persistClaimed(CouponClaimedMessage m) {
        CouponInstanceEntity ins = insertOrderAndInstance(m);

        // 复用 v1 的守卫式回写:issued_stock < total_stock,重放消息不会把 DB 库存扣成负数
        templateMapper.issueOne(m.templateId());

        log.debug("领券落库完成 orderId={} couponId={}", m.orderId(), ins.getCouponId());
    }
```

订单与券实例的组装和 v1 直扣共用同一个私有方法，入参是领券时刻的模板快照：

**源码** · [CouponPersistence.java L72-L96](../citywalk-app/module-coupon/src/main/java/com/citywalk/coupon/service/CouponPersistence.java#L72-L96)

```java
    /** 订单 + 券实例:v1 直扣与 v2 落库共用同一份组装,入参是领券时刻的模板快照 */
    private CouponInstanceEntity insertOrderAndInstance(CouponClaimedMessage m) {
        CouponOrderEntity order = new CouponOrderEntity();
        order.setOrderId(m.orderId());
        order.setUid(m.uid());
        order.setTemplateId(m.templateId());
        order.setPoiId(m.poiId());
        order.setAmount(m.amount());
        order.setStatus(1);
        order.setCreatedAt(LocalDateTime.now());
        orderMapper.insert(order);

        CouponInstanceEntity ins = new CouponInstanceEntity();
        ins.setCouponId(IdGenerator.nextId());
        ins.setOrderId(m.orderId());
        ins.setTemplateId(m.templateId());
        ins.setUid(m.uid());
        ins.setPoiId(m.poiId());
        ins.setStatus(CouponInstanceEntity.STATUS_ISSUED);
        ins.setVerifyCode(CouponService.genVerifyCode());
        ins.setExpireAt(m.expireAt() == null ? null
                : LocalDateTime.ofInstant(Instant.ofEpochMilli(m.expireAt()), ZoneId.systemDefault()));
        instanceMapper.insert(ins);
        return ins;
    }
```

**源码** · [CouponClaimConsumer.java L32-L47](../citywalk-app/module-coupon/src/main/java/com/citywalk/coupon/messaging/CouponClaimConsumer.java#L32-L47)

```java
    @KafkaListener(topics = "${citywalk.coupon.topic:coupon-claimed}", groupId = "coupon-persist")
    public void onClaimed(String payload) {
        CouponClaimedMessage msg;
        try {
            msg = objectMapper.readValue(payload, CouponClaimedMessage.class);
        } catch (Exception e) {
            log.error("领券消息解析失败,跳过(毒丸保护): {}", payload, e);
            return;
        }
        try {
            persistence.persistClaimed(msg);
        } catch (DuplicateKeyException e) {
            log.info("重复消费,幂等跳过 orderId={}", msg.orderId());
        }
        // 其他异常继续上抛 → 容器重试
    }
```

数据库侧的已发放数用带条件的更新累加，上限受总库存约束，重放消息也不会把它加过界：

**源码** · [CouponTemplateMapper.java L15-L22](../citywalk-app/module-coupon/src/main/java/com/citywalk/coupon/mapper/CouponTemplateMapper.java#L15-L22)

```java
    @Update("""
            UPDATE coupon_template
            SET issued_stock = issued_stock + 1
            WHERE template_id = #{templateId}
              AND issued_stock < total_stock
              AND status = 1
            """)
    int issueOne(@Param("templateId") long templateId);
```

**讲解**

- **幂等靠约束**：`order_id` 是主键，`verify_code` 有唯一索引。重复消息第二次插入订单时抛出主键冲突，整个事务回滚，消费者把它当作重复投递直接确认。
- **捕获位置在事务之外**：监听方法调用带事务的 `persistClaimed`，异常在监听方法里捕获。若在事务方法内部捕获后正常返回，事务已被标记为只能回滚，提交时会抛出 `UnexpectedRollbackException`。
- **三类异常三种处理**：JSON 解析失败视为毒丸，记日志跳过；主键冲突视为重复，直接确认；其他数据库异常向上抛出，由容器的错误处理机制重试。

### 2.7 对账

**一句话**：每 5 分钟核对一次 Redis 剩余与数据库剩余，按差异的方向决定以哪一边为准。

**源码** · [CouponReconcileTask.java L60-L85](../citywalk-app/module-coupon/src/main/java/com/citywalk/coupon/reconcile/CouponReconcileTask.java#L60-L85)

```java
    /** @return true 表示发现并修正了漂移 */
    private boolean reconcileOne(CouponTemplateEntity t) {
        long templateId = t.getTemplateId();
        long dbRemaining = t.getTotalStock() - t.getIssuedStock();
        Long redisRemaining = redisStock.remaining(templateId);

        if (redisRemaining == null) {
            redisStock.warmup(templateId, dbRemaining);
            log.info("对账:库存 key 缺失,已预热 template={} remaining={}", templateId, dbRemaining);
            return false;
        }
        if (redisRemaining == dbRemaining) {
            return false;
        }
        if (redisRemaining < dbRemaining) {
            long expectedIssued = t.getTotalStock() - redisRemaining;
            templateMapper.alignIssued(templateId, expectedIssued);
            log.warn("对账:DB 落后于 Redis,回补 template={} issued {} -> {}",
                    templateId, t.getIssuedStock(), expectedIssued);
        } else {
            redisStock.forceSet(templateId, dbRemaining);
            log.warn("对账:Redis 库存高于 DB(疑似被重置或 v1 降级直写),按 DB 修正 template={} remaining {} -> {}",
                    templateId, redisRemaining, dbRemaining);
        }
        return true;
    }
```

**源码** · [CouponTemplateMapper.java L28-L33](../citywalk-app/module-coupon/src/main/java/com/citywalk/coupon/mapper/CouponTemplateMapper.java#L28-L33)

```java
    @Update("""
            UPDATE coupon_template
            SET issued_stock = #{issued}
            WHERE template_id = #{templateId}
            """)
    int alignIssued(@Param("templateId") long templateId, @Param("issued") long issued);
```

**讲解**

| 观察到的情况 | 判断 | 动作 |
|---|---|---|
| Redis 没有库存 key | 尚未预热或 key 丢失 | 用数据库剩余预热 |
| 两边相等 | 一致 | 不处理 |
| Redis 剩余少于数据库剩余 | Redis 已扣，数据库尚未记上（消费滞后或落库失败） | 把数据库已发放数改成 Redis 的口径 |
| Redis 剩余多于数据库剩余 | Redis 被重置过，或降级期间走了数据库直扣 | 以数据库为准回写 Redis |

- 调度参数在配置里：周期 5 分钟，首次延迟 60 秒。
- 只扫描状态为 1 的生效模板。
- 判断依据是数据的流向：Redis 先扣，是预扣的事实；MySQL 后写，是持久账本。落后的一方追平，被重置的一方以账本为准。

### 2.8 核销

**一句话**：券码、门店、状态、有效期四道校验之后，用带期望状态的条件更新完成「已发放 → 已使用」，并发双花只有一个请求生效。

**源码** · [CouponService.java L145-L174](../citywalk-app/module-coupon/src/main/java/com/citywalk/coupon/service/CouponService.java#L145-L174)

```java
    /**
     * 核销(docs/03 §2.5):券码 + 门店 + 状态三重校验,CAS 更新防并发双花。
     * 重复核销/过期/门店不符都以明确业务错误返回——核销方(商户)需要知道失败原因。
     */
    @Transactional
    public long verify(long poiId, String verifyCode) {
        CouponInstanceEntity ins = instanceMapper.selectOne(
                new LambdaQueryWrapper<CouponInstanceEntity>()
                        .eq(CouponInstanceEntity::getVerifyCode, verifyCode));
        if (ins == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "券码无效");
        }
        if (!Objects.equals(ins.getPoiId(), poiId)) {
            throw new BizException("该券不能在此门店使用");
        }
        if (ins.getStatus() != CouponInstanceEntity.STATUS_ISSUED) {
            throw new BizException("券已核销或已失效");
        }
        if (ins.getExpireAt() != null && ins.getExpireAt().isBefore(LocalDateTime.now())) {
            throw new BizException("券已过期");
        }

        int updated = instanceMapper.markVerified(ins.getCouponId());
        if (updated == 0) {
            // 两个并发请求同券核销,只有一个能过 CAS
            throw new BizException("核销冲突,请勿重复操作");
        }
        orderMapper.completeOrder(ins.getOrderId());
        return ins.getCouponId();
    }
```

**源码** · [CouponInstanceMapper.java L14-L20](../citywalk-app/module-coupon/src/main/java/com/citywalk/coupon/mapper/CouponInstanceMapper.java#L14-L20)

```java
    @Update("""
            UPDATE coupon_instance
            SET status = 2, verified_at = NOW(3)
            WHERE coupon_id = #{couponId}
              AND status = 1
            """)
    int markVerified(@Param("couponId") long couponId);
```

**讲解**

- 条件更新 `WHERE coupon_id = ? AND status = 1` 是数据库版的比较并交换：影响行数为 1 表示本次核销成功，为 0 表示已被别的请求抢先。
- 方法带事务，券状态更新与订单完成（`status = 2`）一起提交。

### 2.9 订单号里的用户基因

**一句话**：订单号高位嵌入用户 ID 的后四位，将来按用户分库分表时，从订单号本身就能定位分片。

**源码** · [IdGenerator.java L28-L60](../citywalk-app/platform-common/src/main/java/com/citywalk/platform/common/id/IdGenerator.java#L28-L60)

```java
    /**
     * 订单号 = uid 基因(14bit) << 49 | 相对时间戳(37bit) << 12 | 序列号(12bit)。
     * 时间戳 37bit 自 2025-01-01 起可用约 4.3 年,届时重新设定 TWEPOCH 即可。
     */
    public static long nextOrderId(long uid) {
        long gene = uid % 10000L;
        long tsSeq = timestampSeq() & ((1L << GENE_SHIFT) - 1); // 截断,避免侵占基因位
        return (gene << GENE_SHIFT) | tsSeq;
    }

    /** 从订单号反解 uid 基因,用于路由 */
    public static long orderIdGene(long orderId) {
        return (orderId >>> GENE_SHIFT) & GENE_MASK;
    }

    private static synchronized long timestampSeq() {
        long ts = System.currentTimeMillis();
        if (ts < lastTs) {
            ts = lastTs; // 时钟回拨:退用上次时间戳,宁可延迟也不发重复 ID
        }
        if (ts == lastTs) {
            seq = (seq + 1) & SEQ_MASK;
            if (seq == 0) {
                while ((ts = System.currentTimeMillis()) <= lastTs) {
                    // 自旋等待下一毫秒
                }
            }
        } else {
            seq = 0;
        }
        lastTs = ts;
        return ((ts - TWEPOCH) << 12) | seq;
    }
```

**讲解**

- **位布局**：`基因(14 位) << 49 | 相对时间戳(37 位) << 12 | 序列号(12 位)`。基因取 `uid % 10000`，最大 9999，14 位足够容纳；时间戳从 2025-01-01 起算，可用约 4.3 年。
- **反解路由**：取回基因后对分片数取模即可定位，用户查单与运营按订单号查单都免去了全库广播。
- **时钟回拨**：当前时间小于上次时间戳时沿用上次的时间戳，序列号继续递增；序列号回绕时自旋等待下一毫秒。
- **发号串行**：`synchronized` 保证同一毫秒内序列号不重复，临界区只有几次位运算。

### 2.10 配置与数据表

**源码** · [application.yml L49-L56](../citywalk-app/server/src/main/resources/application.yml#L49-L56)

```yaml
  coupon:
    # 领券实现:redis = v2(Lua 预扣 + Kafka 异步落库);db = v1(压测基线)
    mode: ${COUPON_MODE:redis}
    topic: coupon-claimed
    kafka-enabled: ${COUPON_KAFKA_ENABLED:true}
    reconcile-enabled: true
    producer-timeout-ms: 3000
    reconcile-interval-ms: 300000
```

| 表 | 作用 | 关键列 |
|---|---|---|
| `coupon_template` | 券模板 | `total_stock`、`issued_stock`（数据库侧已发放数）、`per_user` |
| `coupon_order` | 领券订单 | `order_id` 主键（带用户基因）、`uid` |
| `coupon_instance` | 券实例 | `coupon_id` 主键、`verify_code` 唯一索引、`status` |

### 2.11 高频问答

| 问题 | 回答要点 | 证据 |
|---|---|---|
| 怎么防止超卖？ | 判断与扣减在同一段 Lua 脚本里完成，Redis 单线程执行命令，脚本期间其他请求插不进来 | 2.2 |
| Lua 脚本为什么是原子的？ | Redis 对命令的执行是单线程的；6.0 之后网络 IO 可以多线程，命令执行仍然串行 | 2.2 |
| 脚本执行失败会留下副作用吗？ | 不会。两个失败分支都手动把加过的用户计数减回去；Redis 本身不会回滚已执行的写命令 | 2.2 |
| 限领判断为什么要和扣减放进同一个脚本？ | 分成两步后，「判过限领」与「扣减」之间可以插入其他请求，限领会被绕过 | 2.2 |
| 脚本执行很慢会怎样？ | 阻塞整个 Redis，所有请求排队；所以脚本只做常数次操作 | 2.2 |
| Redis 挂了怎么办？ | 调用层把异常收敛成失败结果，入口捕获后改走数据库扣减路径，正确性由行锁保证 | 2.3、2.4 |
| Redis 扣完、Kafka 挂了，订单会丢吗？ | 生产者同步等确认，超时或失败时当前请求同步落库，订单当场写入数据库 | 2.5 |
| 消息重复怎么办？ | 至少一次投递下重复不可避免；订单主键让重复消息在插入时失败，消费者捕获后直接确认 | 2.6 |
| 消息怎么保证不丢？ | 生产端 `acks: all` 加同步确认；消费端处理成功后由容器提交位移；后台对账校正计数 | 2.5–2.7 |
| 为什么要对账？ | 预扣与落库跨 Redis、Kafka、MySQL 三个系统，属于最终一致；对账按差异方向校正计数 | 2.7 |
| 数据库扣减路径的瓶颈在哪？ | 带条件的更新命中主键后锁住这一行，所有并发在同一个行锁上排队，吞吐由锁等待决定 | 2.4、2.6 |
| 行锁锁的是什么？ | InnoDB 行锁加在索引记录上；条件命中主键就只锁这一行，条件不走索引时会锁住扫描过的行 | 2.6 |
| 订单号怎么设计？ | 雪花 ID 的高位嵌入 `uid % 10000`，可从订单号反解分片 | 2.9 |
| 核销怎么防并发双花？ | 带期望状态的条件更新，影响行数为 0 即判定冲突 | 2.8 |

### 2.12 追问与演进

这一节按代码当前的行为如实描述，每一项都给出演进一步的做法。第一项可以在联调环境用「暂停消费者 → 领券 → 触发对账 → 恢复消费者 → 再次对账」的步骤复现。

- **对账与消费进度的配合**（2.7）。对账依据的是某一时点的两个数字。消费组仍有积压时，「回补数据库」把已发放数改成 Redis 的口径，随后排队中的消息被消费又各加一次，已发放数被重复累计；下一轮对账发现数据库偏高，再把 Redis 库存压低，结果是少发一部分券。演进一步：对账前确认消费组滞后量为零；数据库侧以订单表的实际行数为准；漂移连续两轮出现再修正。
- **降级期间的限领**（2.4）。数据库扣减路径只做库存守卫，每人限领依赖 Redis 里的计数，Redis 不可用期间这条规则处于放宽状态。演进一步：降级路径补一次订单表计数校验。
- **请求线程里的数据库读**（2.4）。每次领券先按主键读模板并校验时间窗，写路径在 Redis 与 Kafka 上完成。这次读是一次普通的一致性读，不产生行锁等待；压测时观测到的锁等待来自数据库扣减路径。
- **Redis Cluster 下的脚本**（2.3）。三把 key 没有共同的 hash tag，集群模式下会落到不同槽，脚本调用会报跨槽错误。演进一步：命名改为 `coupon:{tid}:stock` 这类带标签的形式。
- **消费端的重试策略**（2.6）。目前沿用 Spring Kafka 的默认错误处理：同一条记录最多尝试 10 次，间隔为 0，没有死信 Topic。演进一步：配置带退避的错误处理器与死信发布器。
- **限领计数的过期时间**（2.2）。固定 7 天，活动周期更长时计数会提前失效。演进一步：按模板的结束时间设置过期时间。
- **预扣后的库存回补**。当前实现把预扣视为最终结果，适用于免费券。付费秒杀场景需要延迟消息在超时后检查订单状态并回补库存。
- **生产者的阻塞上限**（2.5）。客户端的 `max.block.ms` 保持默认值，broker 不可达且生产者尚无元数据时，`send` 调用本身可能阻塞较久。演进一步：调小该参数并纳入超时预算。
- **领取名单的用途**（2.2）。脚本写入的领取名单目前没有读取方，可以用于逐用户对账。

## 3. 附近推荐：GEO 召回、规则排序与缓存保护

**一句话**：Redis GEO 按半径召回候选，规则排序决定先后，网格化结果缓存与详情缓存把读压力挡在 Redis；每一层都有数据库兜底。

### 3.1 全链路

```text
GET /v1/feed/nearby?lng&lat&radiusKm&limit
  │
  ├─ ① 坐标归入网格，拼出缓存 key（约 100 m 网格 + 0.5 km 半径档 + limit）
  ├─ ② 结果缓存：命中即返回（空结果同样缓存 30~40 秒）
  │      未命中：SETNX 抢回源锁，抢到的线程计算并回填，其余线程短等读结果
  ├─ ③ 召回：Redis GEO 按半径取距离最近的 200 个候选 → 批量取详情
  │      GEO 异常或无候选 → 数据库包围盒查询 + 内存精筛
  └─ ④ 规则排序：评分² × exp(-距离 / 2000 m)，截取 limit 条
```

编排方法把缓存、召回与排序串起来：

**源码** · [NearbyService.java L44-L59](../citywalk-app/module-feed/src/main/java/com/citywalk/feed/service/NearbyService.java#L44-L59)

```java
    public List<RankService.RankedItem> nearby(double lng, double lat, double radiusKm, int limit) {
        String key = NearbyResultCache.buildKey(lng, lat, radiusKm, limit);
        return resultCache.getOrLoad(key, () -> compute(lng, lat, radiusKm, limit));
    }

    /** 缓存未命中时的完整计算:GEO 召回 → 详情 → 排序 */
    private List<RankService.RankedItem> compute(double lng, double lat, double radiusKm, int limit) {
        List<RankService.Candidate> candidates = recallFromRedis(lng, lat, radiusKm);
        if (candidates.isEmpty()) {
            log.debug("Redis GEO 无候选,走 DB 兜底 lng={} lat={}", lng, lat);
            candidates = recallFromDb(lng, lat, radiusKm);
        }
        return rankService.rank(candidates).stream()
                .limit(limit)
                .toList();
    }
```

### 3.2 GEO 索引与召回

**一句话**：POI 写入后同步登记到 Redis 的 GEO 集合；查询时一条命令拿到候选、距离与近到远的顺序。

POI 写入时同步登记 GEO：

**源码** · [PoiService.java L34-L49](../citywalk-app/module-poi/src/main/java/com/citywalk/poi/service/PoiService.java#L34-L49)

```java
    public long create(PoiEntity poi) {
        if (poi.getStatus() == null) {
            poi.setStatus(1);
        }
        poiMapper.insert(poi);
        try {
            redis.opsForGeo().add(GEO_KEY,
                    new Point(poi.getLng().doubleValue(), poi.getLat().doubleValue()),
                    String.valueOf(poi.getPoiId()));
        } catch (Exception e) {
            log.warn("GEO 索引写入失败(不影响主流程,可由对账任务补): {}", e.getMessage());
        }
        // 新 id 进布隆:增量覆盖,全量由 BloomWarmupTask 兜底(W3)
        detailCache.addToBloom(poi.getPoiId());
        return poi.getPoiId();
    }
```

召回：

**源码** · [NearbyService.java L62-L92](../citywalk-app/module-feed/src/main/java/com/citywalk/feed/service/NearbyService.java#L62-L92)

```java
    private List<RankService.Candidate> recallFromRedis(double lng, double lat, double radiusKm) {
        try {
            Circle circle = new Circle(new Point(lng, lat), new Distance(radiusKm, Metrics.KILOMETERS));
            RedisGeoCommands.GeoRadiusCommandArgs args = RedisGeoCommands.GeoRadiusCommandArgs
                    .newGeoRadiusArgs()
                    .includeDistance()
                    .sortAscending()
                    .limit(CANDIDATE_LIMIT);
            GeoResults<RedisGeoCommands.GeoLocation<String>> results =
                    redis.opsForGeo().radius(PoiService.GEO_KEY, circle, args);
            if (results == null) {
                return List.of();
            }
            List<Long> ids = new ArrayList<>();
            Map<Long, Double> distById = new HashMap<>();
            for (GeoResult<RedisGeoCommands.GeoLocation<String>> r : results) {
                long id = Long.parseLong(r.getContent().getName());
                ids.add(id);
                distById.put(id, r.getDistance().getValue() * 1000); // km → m
            }
            List<RankService.Candidate> candidates = new ArrayList<>(ids.size());
            for (PoiEntity p : poiService.listByIds(ids)) {
                candidates.add(toCandidate(p, distById.getOrDefault(p.getPoiId(),
                        GeoUtil.distanceMeters(lng, lat, p.getLng().doubleValue(), p.getLat().doubleValue()))));
            }
            return candidates;
        } catch (Exception e) {
            log.warn("Redis GEO 不可用,降级 DB 兜底: {}", e.getMessage());
            return List.of();
        }
    }
```

**讲解**

- **GEO 的底层**：Redis 把经纬度编码成 52 位整数，作为有序集合的 score，POI ID 是 member。编码采用 geohash 的交错位设计，位置越近的点，二进制前缀相同的位数越多。范围查询先按编码区间圈出候选，再对候选精确计算球面距离并过滤排序。
- **索引写入与主流程解耦**：GEO 写失败只记日志，不影响 POI 入库；全量索引可以用造数脚本的 `--redis` 参数重建。
- **召回与排序分开**：召回只取距离最近的 200 个候选，排序决定这 200 个的先后。
- **详情补全**：拿到 ID 列表后批量查数据库补齐名称、评分等字段；距离取自 GEO 的返回值，缺失时用 Haversine 公式补算。

### 3.3 数据库兜底

**一句话**：GEO 不可用或没有候选时，按经纬度包围盒走索引取候选，再在内存里精筛与排序。

SQL 按包围盒取候选：

**源码** · [PoiMapper.java L16-L27](../citywalk-app/module-poi/src/main/java/com/citywalk/poi/mapper/PoiMapper.java#L16-L27)

```java
    @Select("""
            SELECT * FROM poi
            WHERE status = 1
              AND lng BETWEEN #{minLng} AND #{maxLng}
              AND lat BETWEEN #{minLat} AND #{maxLat}
            LIMIT #{limit}
            """)
    List<PoiEntity> searchInBox(@Param("minLng") double minLng,
                                @Param("maxLng") double maxLng,
                                @Param("minLat") double minLat,
                                @Param("maxLat") double maxLat,
                                @Param("limit") int limit);
```

内存里的精筛与排序：

**源码** · [PoiService.java L81-L99](../citywalk-app/module-poi/src/main/java/com/citywalk/poi/service/PoiService.java#L81-L99)

```java
    public List<PoiEntity> searchNearby(double lng, double lat, double radiusKm,
                                        String keyword, String category, int limit) {
        double latDelta = radiusKm / 111.0;
        double lngDelta = radiusKm / (111.0 * Math.max(0.2, Math.cos(Math.toRadians(lat))));
        List<PoiEntity> candidates = poiMapper.searchInBox(
                lng - lngDelta, lng + lngDelta, lat - latDelta, lat + latDelta, limit * 5);

        return candidates.stream()
                .filter(p -> GeoUtil.distanceMeters(lng, lat,
                        p.getLng().doubleValue(), p.getLat().doubleValue()) <= radiusKm * 1000)
                .filter(p -> category == null || category.isBlank()
                        || category.equals(p.getCategory()))
                .filter(p -> keyword == null || keyword.isBlank()
                        || p.getName().contains(keyword))
                .sorted(Comparator.comparingDouble(p ->
                        GeoUtil.distanceMeters(lng, lat, p.getLng().doubleValue(), p.getLat().doubleValue())))
                .limit(limit)
                .toList();
    }
```

**讲解**

- **包围盒换算**：纬度 1 度约 111 公里；经度 1 公里对应的度数随纬度变化，除以纬度的余弦得到，余弦下限取 0.2 避免除零。
- **索引**：`idx_lng_lat (lng, lat)` 承接范围查询。
- **行数上限**：SQL 取 `limit × 5` 行，给后面的距离、品类、关键词过滤留余量。

### 3.4 规则排序与替换缝

**一句话**：当前用零依赖的规则打分；排序收敛在一个接口后面，换模型只动一个 Spring Bean。

排序接口与两个数据结构：

**源码** · [RankService.java L13-L26](../citywalk-app/module-feed/src/main/java/com/citywalk/feed/rank/RankService.java#L13-L26)

```java
public interface RankService {

    List<RankedItem> rank(List<Candidate> candidates);

    /** 候选:POI + 与用户的直线距离(米) */
    record Candidate(long poiId, String name, String category,
                     double rating, Integer priceAvg,
                     double distanceMeters, double lng, double lat) {
    }

    /** 结果:候选 + 最终分数(降序) */
    record RankedItem(Candidate candidate, double score) {
    }
}
```

规则实现：

**源码** · [RuleRankService.java L18-L32](../citywalk-app/module-feed/src/main/java/com/citywalk/feed/rank/RuleRankService.java#L18-L32)

```java
    private static final double RADIUS_FACTOR_M = 2000.0;

    @Override
    public List<RankedItem> rank(List<Candidate> candidates) {
        return candidates.stream()
                .map(c -> new RankedItem(c, score(c)))
                .sorted(Comparator.comparingDouble(RankedItem::score).reversed())
                .toList();
    }

    double score(Candidate c) {
        double base = c.rating() * c.rating();
        return base * Math.exp(-c.distanceMeters() / RADIUS_FACTOR_M);
    }
}
```

**讲解**

- **公式**：`评分² × exp(-距离米数 / 2000)`。评分取平方放大优质供给的差距；距离按指数衰减，2 公里处约为 37%，5 公里处约为 8%。
- **距离进入打分**：用户愿意为好店多走一段路，距离作为衰减因子参与打分，可以保留稍远处的优质供给。
- **接口即替换缝**：调用方只依赖 `RankService`。样本量到位后新增一个 LightGBM 实现类并替换 Bean，召回与缓存代码无需改动；规则实现同时保留为降级路径。

### 3.5 结果缓存：网格 key、单飞、抖动、负缓存

**一句话**：把连续的坐标归并到网格，让相邻用户共享同一次计算结果；热点过期时只放一个请求回源；过期时间加随机抖动。

网格 key 的拼法：

**源码** · [NearbyResultCache.java L48-L54](../citywalk-app/module-feed/src/main/java/com/citywalk/feed/cache/NearbyResultCache.java#L48-L54)

```java
    /** 网格化缓存 key:同网格(±50m)同半径档的用户共享一份结果 */
    public static String buildKey(double lng, double lat, double radiusKm, int limit) {
        long lngCell = Math.round(lng * 1000);
        long latCell = Math.round(lat * 1000);
        int radiusBucket = (int) Math.round(radiusKm * 2);
        return "feed:nearby:" + lngCell + ":" + latCell + ":" + radiusBucket + ":" + limit;
    }
```

读取与单飞：

**源码** · [NearbyResultCache.java L56-L80](../citywalk-app/module-feed/src/main/java/com/citywalk/feed/cache/NearbyResultCache.java#L56-L80)

```java
    public List<RankService.RankedItem> getOrLoad(String key, Supplier<List<RankService.RankedItem>> loader) {
        if (!props.cacheEnabled()) {
            return loader.get();
        }
        try {
            String cached = redis.opsForValue().get(key);
            if (cached != null) {
                return decode(cached);
            }
            Boolean locked = redis.opsForValue().setIfAbsent(lockKey(key), "1", Duration.ofSeconds(2));
            if (Boolean.TRUE.equals(locked)) {
                try {
                    List<RankService.RankedItem> loaded = loader.get();
                    put(key, loaded);
                    return loaded;
                } finally {
                    redis.delete(lockKey(key));
                }
            }
            return waitForFill(key, loader);
        } catch (Exception e) {
            log.warn("feed 缓存路径异常,直接重算: {}", e.getMessage());
            return loader.get();
        }
    }
```

等待回填：

**源码** · [NearbyResultCache.java L91-L107](../citywalk-app/module-feed/src/main/java/com/citywalk/feed/cache/NearbyResultCache.java#L91-L107)

```java
    private List<RankService.RankedItem> waitForFill(String key, Supplier<List<RankService.RankedItem>> loader) {
        long deadline = System.currentTimeMillis() + props.lockWaitMs();
        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return loader.get();
            }
            String cached = redis.opsForValue().get(key);
            if (cached != null) {
                return decode(cached);
            }
        }
        log.debug("等待 feed 回填超时,直接重算 key={}", key);
        return loader.get();
    }
```

TTL 抖动：

**源码** · [NearbyResultCache.java L118-L123](../citywalk-app/module-feed/src/main/java/com/citywalk/feed/cache/NearbyResultCache.java#L118-L123)

```java
    private Duration jitteredTtl() {
        long jitter = props.ttlJitterSeconds() > 0
                ? ThreadLocalRandom.current().nextLong(props.ttlJitterSeconds())
                : 0;
        return Duration.ofSeconds(props.ttlSeconds() + jitter);
    }
```

配置：

**源码** · [application.yml L65-L69](../citywalk-app/server/src/main/resources/application.yml#L65-L69)

```yaml
  feed:
    cache-enabled: ${FEED_CACHE_ENABLED:true}
    ttl-seconds: 30
    ttl-jitter-seconds: 10
    lock-wait-ms: 300
```

**讲解**

- **网格化 key**：经纬度乘 1000 后取整（约 100 米一格），半径乘 2 取整（0.5 公里一档），再加上 limit。相距几十米的用户查的是同一个 key。代价是格子边缘的用户拿到的结果中心最多偏移约 50 米，对「附近推荐」没有感知。
- **单飞（singleflight）**：未命中时用 `SETNX` 抢一把 2 秒的回源锁，抢到的线程计算并回填；其余线程每 50 毫秒读一次缓存，最多等 300 毫秒，超时后自己计算。可用性优先于严格的单飞：持锁线程出问题时，等待方有出路。
- **TTL 抖动**：30 秒加 0 到 10 秒的随机数，同一批写入的 key 错峰过期。
- **负缓存**：空结果（无人区坐标）同样写入缓存，同样的坐标反复请求不会反复落到数据库。
- **降级**：缓存路径上任何异常都退化为直接计算。

### 3.6 POI 详情缓存

**一句话**：布隆过滤器、单飞回源、TTL 抖动、负缓存四种手段集中在一个缓存组件里，Redis 异常时直接回源。

读取：

**源码** · [PoiDetailCache.java L51-L87](../citywalk-app/module-poi/src/main/java/com/citywalk/poi/cache/PoiDetailCache.java#L51-L87)

```java
    public PoiEntity get(long poiId, Supplier<PoiEntity> dbLoader) {
        if (!props.cacheEnabled() && !props.bloomEnabled()) {
            return dbLoader.get();
        }
        try {
            // 1) 布隆:一定不存在 → 直接判无,不碰缓存不碰 DB
            if (props.bloomEnabled() && !bloom.mightContain(RedisBloomFilter.BLOOM_KEY, poiId)) {
                return null;
            }
            if (!props.cacheEnabled()) {
                return dbLoader.get();
            }

            // 2) 缓存命中(含负缓存)
            String cached = redis.opsForValue().get(detailKey(poiId));
            if (cached != null) {
                return decode(cached);
            }

            // 3) 击穿保护:抢到锁的线程回源,其余线程短等读结果
            Boolean locked = redis.opsForValue().setIfAbsent(
                    lockKey(poiId), "1", Duration.ofSeconds(3));
            if (Boolean.TRUE.equals(locked)) {
                try {
                    PoiEntity loaded = dbLoader.get();
                    put(poiId, loaded);
                    return loaded;
                } finally {
                    redis.delete(lockKey(poiId));
                }
            }
            return waitForFill(poiId, dbLoader);
        } catch (Exception e) {
            log.warn("POI 缓存路径异常,回源 DB poiId={}: {}", poiId, e.getMessage());
            return dbLoader.get();
        }
    }
```

写入：

**源码** · [PoiDetailCache.java L98-L111](../citywalk-app/module-poi/src/main/java/com/citywalk/poi/cache/PoiDetailCache.java#L98-L111)

```java
    private void put(long poiId, PoiEntity poi) {
        try {
            if (poi == null) {
                // 负缓存:防止同一个坏 id 反复穿透到 DB
                redis.opsForValue().set(detailKey(poiId), NULL_MARKER,
                        Duration.ofSeconds(NEGATIVE_TTL_SECONDS));
                return;
            }
            redis.opsForValue().set(detailKey(poiId), objectMapper.writeValueAsString(poi),
                    jitteredTtl());
        } catch (Exception e) {
            log.warn("POI 缓存写入失败 poiId={}: {}", poiId, e.getMessage());
        }
    }
```

配置：

**源码** · [application.yml L57-L64](../citywalk-app/server/src/main/resources/application.yml#L57-L64)

```yaml
  poi:
    # W3 三件套:布隆防穿透 / 单飞防击穿 / TTL 抖动防雪崩(对比压测可关)
    bloom-enabled: true
    cache-enabled: ${POI_CACHE_ENABLED:true}
    detail-ttl-seconds: 300
    ttl-jitter-seconds: 60
    lock-wait-ms: 500
    bloom-rebuild-interval-ms: 600000
```

**讲解**

- **读取顺序**：布隆判定「一定不存在」直接返回；读缓存；未命中则抢锁回源或等待回填。
- **布隆**：返回「可能存在」才继续，误判的代价只是多查一次数据库。
- **单飞锁**：3 秒过期，等待方每 50 毫秒轮询，最多等 500 毫秒。
- **负缓存**：数据库也没有的 ID 写入特殊占位串 `\u0000null`，60 秒过期。
- **TTL**：300 秒加 0 到 60 秒随机数。
- **开关**：`POI_CACHE_ENABLED=false` 回到纯数据库路径，用于对比压测。

### 3.7 布隆过滤器与重建

**一句话**：一千万位的 Redis Bitmap 加三个哈希位置，回答「一定不存在」或「可能存在」；每 10 分钟全量重建一次，重建用暂存 key 加原子改名完成。

常量：

**源码** · [RedisBloomFilter.java L26-L29](../citywalk-app/module-poi/src/main/java/com/citywalk/poi/cache/RedisBloomFilter.java#L26-L29)

```java
    public static final String BLOOM_KEY = "poi:bloom";
    static final String STAGING_KEY = BLOOM_KEY + ":staging";
    private static final int BITS = 10_000_000;
    private static final int K = 3;
```

查询：

**源码** · [RedisBloomFilter.java L43-L51](../citywalk-app/module-poi/src/main/java/com/citywalk/poi/cache/RedisBloomFilter.java#L43-L51)

```java
    public boolean mightContain(String key, long id) {
        for (long p : positions(id)) {
            Boolean bit = redis.opsForValue().getBit(key, p);
            if (!Boolean.TRUE.equals(bit)) {
                return false; // 任何一个位为 0,一定不存在
            }
        }
        return true;
    }
```

位置计算：

**源码** · [RedisBloomFilter.java L68-L78](../citywalk-app/module-poi/src/main/java/com/citywalk/poi/cache/RedisBloomFilter.java#L68-L78)

```java
    /** 双重散列:SHA-256 的前 16 字节拆成两个 64bit,推导 K 个位下标 */
    private static long[] positions(long id) {
        byte[] digest = sha256(Long.toString(id));
        long h1 = leLong(digest, 0);
        long h2 = leLong(digest, 8) | 1; // 奇数化,保证步进非零
        long[] pos = new long[K];
        for (int i = 0; i < K; i++) {
            pos[i] = Math.floorMod(h1 + (long) i * h2, BITS);
        }
        return pos;
    }
```

原子换名：

**源码** · [RedisBloomFilter.java L54-L62](../citywalk-app/module-poi/src/main/java/com/citywalk/poi/cache/RedisBloomFilter.java#L54-L62)

```java
    public boolean swapStaging() {
        try {
            redis.rename(STAGING_KEY, BLOOM_KEY);
            return true;
        } catch (Exception e) {
            log.warn("布隆过滤器换名失败(staging 可能不存在): {}", e.getMessage());
            return false;
        }
    }
```

全量重建：

**源码** · [BloomWarmupTask.java L35-L63](../citywalk-app/module-poi/src/main/java/com/citywalk/poi/cache/BloomWarmupTask.java#L35-L63)

```java
    @Scheduled(fixedDelayString = "${citywalk.poi.bloom-rebuild-interval-ms:600000}",
            initialDelayString = "30000")
    public void rebuild() {
        long start = System.currentTimeMillis();
        String staging = bloom.stagingKey();
        long lastId = 0L;
        long count = 0L;
        while (true) {
            List<Long> ids = poiMapper.selectIdsAfter(lastId, PAGE);
            if (ids.isEmpty()) {
                break;
            }
            for (long id : ids) {
                bloom.add(staging, id);
            }
            lastId = ids.get(ids.size() - 1);
            count += ids.size();
            if (ids.size() < PAGE) {
                break;
            }
        }
        if (count == 0) {
            log.info("布隆重建跳过:库里没有 POI");
            return;
        }
        boolean swapped = bloom.swapStaging();
        log.info("布隆过滤器重建完成 count={} swapped={} 耗时 {}ms",
                count, swapped, System.currentTimeMillis() - start);
    }
```

**讲解**

- **写入与查询**：写入把三个位置置 1；查询看三个位置是否全为 1。有 0 就一定不存在；全为 1 只能说可能存在。
- **位置计算**：对 ID 的字符串形式做一次 SHA-256，前 8 字节与后 8 字节拆成两个 64 位整数，用 `h1 + i × h2` 推导三个位置。步长取奇数，保证不为 0。
- **误判率**：位数 m、元素 n、哈希个数 k 满足 `(1 - e^(-kn/m))^k`。一百万 POI、一千万位、k = 3 时约 1.7%；k 取 7 时理论最优，约 0.8%。
- **误判方向安全**：存在的 ID 永远回答「可能存在」；不存在的 ID 可能被误判为存在，代价是多查一次数据库。
- **不能删除**：一个位可能被多个 ID 共用，清掉会误伤其他 ID，所以用全量重建来淘汰。
- **重建过程**：按主键游标分页扫描（每页 5000，跳过已关闭的 POI），写入暂存 key，完成后 `RENAME` 到活跃 key。改名是单条命令，读方要么看到旧位图，要么看到新位图。
- **增量**：新建 POI 在写路径上直接置位。

### 3.8 高频问答

| 问题 | 回答要点 | 证据 |
|---|---|---|
| Redis GEO 的原理？ | 经纬度编码成 52 位整数作为有序集合的 score；按编码区间粗筛，再精算球面距离过滤排序 | 3.2 |
| 为什么不用 MySQL 空间索引？ | 附近查询是高频纯读，放在内存数据库更合适；数据库包围盒查询保留为兜底路径 | 3.3 |
| 缓存穿透怎么处理？ | 布隆过滤器挡住一定不存在的 ID；数据库也没有的写入 60 秒负缓存；附近推荐的空结果同样缓存 | 3.5–3.7 |
| 缓存击穿怎么处理？ | `SETNX` 抢回源锁，一个线程回源，其余线程短等读结果，超时后自己回源 | 3.5、3.6 |
| 缓存雪崩怎么处理？ | TTL 加随机抖动错峰过期；Redis 整体故障时各链路都有数据库兜底 | 3.5、3.6 |
| 布隆过滤器为什么不能删除？ | 位被多个 ID 共用；淘汰靠暂存 key 加 `RENAME` 的全量重建 | 3.7 |
| `RENAME` 为什么能保证读方看到完整位图？ | 它是单条命令，由 Redis 串行执行，不存在改到一半的中间态 | 3.7 |
| 缓存 key 怎么设计？ | 坐标归到约 100 米网格，半径归到 0.5 公里档，用精度换命中率 | 3.5 |
| 排序公式是什么？怎么演进？ | 评分平方乘距离指数衰减；排序在接口后面，换 LightGBM 只替换实现类 | 3.4 |
| Redis 挂了推荐还能用吗？ | 结果缓存与 GEO 都有降级：直接计算，计算内再退到数据库包围盒 | 3.3、3.5 |
| 缓存一致性怎么保证？ | 读多写少的场景选短 TTL 自然过期，一致性窗口等于 TTL；主动失效可用延迟双删或订阅 binlog | 3.5、3.6 |

### 3.9 追问与演进

- **候选按距离截断**（3.2）。召回取距离最近的 200 个，评分只在这 200 个里起作用。按造数脚本的密度（上海约每平方公里九百多个 POI），这 200 个都在约 260 米以内，距离衰减实际作用的范围很小。演进一步：按距离分档多路召回，或提高候选上限后再截断。
- **包围盒的行数上限在过滤之前**（3.3）。SQL 没有排序，按 `(lng, lat)` 索引顺序取到的行集中在包围盒西侧边缘，距离、品类、关键词过滤在内存里进行。数据密集时结果稀少且偏远，AI 找店工具走的就是这条路径。演进一步：品类与关键词条件下推到 SQL，按距离排序后再限制行数。
- **缓存值损坏时的返回**（3.5、3.6）。反序列化失败时，附近推荐返回空列表，POI 详情返回「不存在」，注释写的是「视为未命中」。演进一步：解码失败后删除该 key 并回源。
- **布隆重建的细节**（3.7）。逐位置写入没有使用 pipeline，百万级 POI 的重建耗时取决于网络往返；重建收尾阶段新建的 POI 可能不在新位图里，由写路径的增量置位和下一轮重建收敛。演进一步：pipeline 批量写入。
- **单飞锁的边界**（3.5、3.6）。释放锁时不校验归属；持锁线程耗时超过锁的过期时间时，锁可能被其他线程接管。演进一步：锁值存入唯一标识，释放时用脚本比对。
- **GEO 索引的补偿**（3.2）。写路径上 GEO 写失败只记日志，目前依靠造数脚本全量重建。演进一步：定时任务对比数据库与 GEO 集合并补齐。

## 4. 内容：状态机 CAS 与 Outbox

**一句话**：内容状态迁移集中在一张转移表里并用条件更新防并发；数据库与搜索索引的同步走 Outbox，事件与业务数据在同一个事务里写入，投递器异步搬运到 Kafka。

### 4.1 全链路

```text
发布 / 状态迁移
  │
  ├─ ① 校验迁移合法性（转移表）
  ├─ ② 条件更新：WHERE content_id = ? AND audit_status = 期望值
  └─ ③ 同一个事务写 outbox 表（待投递）
            │
            ▼  投递器：每 1 秒，SKIP LOCKED 锁一批（≤ 100 条），逐条发 Kafka
            │
            ▼  消费者：content.published / online → 写索引；content.offline → 删索引
```

### 4.2 状态机

**一句话**：六个状态、一张转移表；执行时用带期望状态的条件更新，并发下只有一次迁移生效。

状态枚举与转移表：

**源码** · [ContentStatus.java L31-L43](../citywalk-app/module-content/src/main/java/com/citywalk/content/domain/ContentStatus.java#L31-L43)

```java
    private static final Map<ContentStatus, Set<ContentStatus>> TRANSITIONS = Map.of(
            DRAFT, EnumSet.of(PENDING),
            PENDING, EnumSet.of(AUDITING),
            AUDITING, EnumSet.of(ONLINE, REJECTED),
            REJECTED, EnumSet.of(PENDING),          // 申诉重审
            ONLINE, EnumSet.of(OFFLINE),            // 作者或运营下线
            OFFLINE, EnumSet.of(ONLINE)             // 重新上线需重新过审?演示从简,直接允许
    );

    /** 状态迁移合法性判断:所有状态变更必须经过本方法,配合 CAS 更新防并发 */
    public boolean canTransitionTo(ContentStatus target) {
        return TRANSITIONS.getOrDefault(this, EnumSet.noneOf(ContentStatus.class)).contains(target);
    }
```

迁移入口：

**源码** · [ContentService.java L52-L72](../citywalk-app/module-content/src/main/java/com/citywalk/content/service/ContentService.java#L52-L72)

```java
    @Transactional
    public void transition(long contentId, ContentStatus target) {
        ContentEntity content = contentMapper.selectById(contentId);
        if (content == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "内容不存在");
        }
        int expect = content.getAuditStatus();
        ContentStateMachine.transition(content, target);
        int updated = contentMapper.update(null, new LambdaUpdateWrapper<ContentEntity>()
                .eq(ContentEntity::getContentId, contentId)
                .eq(ContentEntity::getAuditStatus, expect)
                .set(ContentEntity::getAuditStatus, target.getCode()));
        if (updated == 0) {
            throw new BizException("状态已变更,请刷新后重试(CAS 竞争)");
        }
        if (target == ContentStatus.ONLINE) {
            writeOutbox(content, "content.online");
        } else if (target == ContentStatus.OFFLINE) {
            writeOutbox(content, "content.offline");
        }
    }
```

**讲解**

- **规则只有一份**：合法迁移写在转移表里，例如 `AUDITING → ONLINE / REJECTED`、`REJECTED → PENDING`（申诉重审）、`ONLINE ↔ OFFLINE`。草稿不能直接上线。下线后可以直接重新上线，代码注释说明是演示从简。
- **先查表再 CAS**：读出当前状态，查表确认合法，再用带期望状态的条件更新落库。影响行数为 0 说明期间被别人改过，返回「状态已变更，请刷新后重试」。
- **事件跟着成功的迁移走**：上线与下线各补一条 Outbox 事件，CAS 失败时不写事件。

### 4.3 Outbox 写侧

**一句话**：要发的事件作为一行数据，和业务写在同一个本地事务里，要么一起提交，要么一起回滚。

发布：

**源码** · [ContentService.java L40-L46](../citywalk-app/module-content/src/main/java/com/citywalk/content/service/ContentService.java#L40-L46)

```java
    @Transactional
    public long publish(ContentEntity content) {
        content.setAuditStatus(ContentStatus.PENDING.getCode());
        contentMapper.insert(content);
        writeOutbox(content, "content.published");
        return content.getContentId();
    }
```

写 Outbox：

**源码** · [ContentService.java L83-L110](../citywalk-app/module-content/src/main/java/com/citywalk/content/service/ContentService.java#L83-L110)

```java
    private void writeOutbox(ContentEntity content, String event) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("event", event);
            payload.put("contentId", content.getContentId());
            payload.put("authorId", content.getAuthorId());
            payload.put("type", content.getType());
            payload.put("title", content.getTitle());
            payload.put("body", content.getBody());
            payload.put("poiIds", content.getPoiIds());
            payload.put("lng", content.getLng());
            payload.put("lat", content.getLat());
            payload.put("auditStatus", content.getAuditStatus());

            OutboxEntity outbox = new OutboxEntity();
            outbox.setEventId(IdGenerator.nextId());
            outbox.setTopic(topic);
            outbox.setEventKey(String.valueOf(content.getContentId()));
            outbox.setPayload(objectMapper.writeValueAsString(payload));
            outbox.setStatus(OutboxEntity.STATUS_PENDING);
            outbox.setRetryCount(0);
            outbox.setCreatedAt(LocalDateTime.now());
            outboxMapper.insert(outbox);
        } catch (Exception e) {
            // outbox 写失败让整个事务回滚:宁可内容发不出去,不能出现「无事件的上线内容」
            throw new IllegalStateException("outbox 写入失败: " + e.getMessage(), e);
        }
    }
```

**讲解**

- **双写问题的两种时序**：先发消息再提交事务，事务回滚后消息已经出去，消费者处理了一条不存在的数据；先提交事务再发消息，发送失败后数据生效了却没有任何下游得知。Outbox 让事件在事务提交之前只存在于数据库里，消息只会在提交之后发出，两种时序的风险都被消除。
- **写入失败即回滚**：Outbox 行写不进去时抛出异常，整个事务回滚，避免出现「没有事件的上线内容」。
- **分区键**：`event_key` 取内容 ID，同一内容的事件进入同一分区，消费侧保序。

### 4.4 投递器

**一句话**：定时任务用 `FOR UPDATE SKIP LOCKED` 锁一批待发事件，逐条发到 Kafka，成功标记已投递，失败计数，五次后转死信状态。

锁定待发事件：

**源码** · [OutboxMapper.java L20-L27](../citywalk-app/module-content/src/main/java/com/citywalk/content/mapper/OutboxMapper.java#L20-L27)

```java
    @Select("""
            SELECT * FROM outbox
            WHERE status = 0
            ORDER BY event_id
            LIMIT #{limit}
            FOR UPDATE SKIP LOCKED
            """)
    List<OutboxEntity> lockPending(@Param("limit") int limit);
```

投递循环：

**源码** · [OutboxPublisher.java L38-L59](../citywalk-app/module-content/src/main/java/com/citywalk/content/outbox/OutboxPublisher.java#L38-L59)

```java
    @Scheduled(fixedDelay = 1000, initialDelay = 5000)
    @Transactional
    public void deliverPending() {
        List<OutboxEntity> batch = outboxMapper.lockPending(BATCH_SIZE);
        if (batch.isEmpty()) {
            return;
        }
        int ok = 0;
        for (OutboxEntity event : batch) {
            try {
                kafka.send(event.getTopic(), event.getEventKey(), event.getPayload())
                        .get(SEND_TIMEOUT_MS, TimeUnit.MILLISECONDS);
                outboxMapper.markPublished(event.getEventId());
                ok++;
            } catch (Exception e) {
                outboxMapper.markFailed(event.getEventId(), MAX_RETRY);
                log.warn("outbox 投递失败 eventId={} key={} 下轮重试: {}",
                        event.getEventId(), event.getEventKey(), e.getMessage());
            }
        }
        log.debug("outbox 本轮投递 {}/{} 条", ok, batch.size());
    }
```

失败计数：

**源码** · [OutboxMapper.java L36-L43](../citywalk-app/module-content/src/main/java/com/citywalk/content/mapper/OutboxMapper.java#L36-L43)

```java
    /** 失败重试:计数 +1,超过上限转死信(人工介入),否则回到待投递 */
    @Update("""
            UPDATE outbox
            SET retry_count = retry_count + 1,
                status = IF(retry_count + 1 >= #{maxRetry}, 2, 0)
            WHERE event_id = #{eventId}
            """)
    int markFailed(@Param("eventId") long eventId, @Param("maxRetry") int maxRetry);
```

**讲解**

- **SKIP LOCKED**：多个实例同时扫描时，被其他实例锁住的行直接跳过，各自取到互不重叠的一批，互不等待。普通的 `FOR UPDATE` 会让后到的实例阻塞在同一个行锁上，多实例退化成串行。
- **投递语义**：至少一次。Kafka 确认之后、事务提交之前宕机，事件会再次投递，因此消费端必须幂等。
- **有界重试**：失败一次计数加一，达到 5 次后状态置为 2（死信），留给人工处理，避免一条坏事件无限重试。
- **批量**：每批最多 100 条，单条发送最多等 1 秒确认。
- **调度与事务**：方法同时标注 `@Scheduled` 与 `@Transactional`，每轮执行一个完整的事务。

### 4.5 消费与索引

**一句话**：消费者把内容事件同步到 Elasticsearch，按内容 ID 覆盖写入，重复消费结果相同。

消费：

**源码** · [ContentEventConsumer.java L28-L42](../citywalk-app/module-content/src/main/java/com/citywalk/content/messaging/ContentEventConsumer.java#L28-L42)

```java
    @KafkaListener(topics = "${citywalk.content.topic:content-events}", groupId = "content-es-sync")
    public void onEvent(String payload) {
        try {
            JsonNode node = objectMapper.readTree(payload);
            String event = node.path("event").asText("");
            long contentId = node.path("contentId").asLong();
            switch (event) {
                case "content.published", "content.online" -> indexer.upsert(toEntity(node));
                case "content.offline" -> indexer.remove(contentId);
                default -> log.warn("未知内容事件,跳过: {}", event);
            }
        } catch (Exception e) {
            log.error("内容事件处理失败(毒丸保护,跳过): {}", payload, e);
        }
    }
```

写入索引：

**源码** · [EsContentIndexer.java L55-L60](../citywalk-app/module-content/src/main/java/com/citywalk/content/search/EsContentIndexer.java#L55-L60)

```java
            restClient.put()
                    .uri("/content/_doc/{id}", content.getContentId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(objectMapper.writeValueAsString(doc))
                    .retrieve()
                    .toBodilessEntity();
```

**讲解**

- **幂等来源**：按 ID 的 `PUT` 是覆盖语义，同一事件消费多次结果一致。
- **索引失败的取舍**：失败只记日志，位移照常提交。内容主数据在 MySQL，搜索索引是可重建的派生数据，下一次内容变更会重新索引。
- **毒丸保护**：解析失败或未知事件整体捕获，不阻塞分区。
- **实现切换**：ES 索引实现挂在 Spring 的 `full` profile 下；未开启时由空实现接住，接口不变。

### 4.6 搜索兜底

**一句话**：搜索读路径收敛在接口后面，当前实现用数据库模糊匹配，只查上线内容并限制行数。

**源码** · [DbContentSearcher.java L20-L36](../citywalk-app/module-content/src/main/java/com/citywalk/content/search/DbContentSearcher.java#L20-L36)

```java
@Service
@Profile("!full")
@RequiredArgsConstructor
public class DbContentSearcher implements ContentSearcher {

    private final ContentMapper contentMapper;

    @Override
    public List<ContentEntity> search(String keyword, int limit) {
        return contentMapper.selectList(new LambdaQueryWrapper<ContentEntity>()
                .eq(ContentEntity::getAuditStatus, ContentStatus.ONLINE.getCode())
                .and(w -> w.like(ContentEntity::getTitle, keyword)
                        .or()
                        .like(ContentEntity::getBody, keyword))
                .orderByDesc(ContentEntity::getContentId)
                .last("LIMIT " + Math.min(limit, 50)));
    }
```

**讲解**

- `%keyword%` 形式的模糊匹配走不了索引，所以限定只查上线内容并强制 `LIMIT`，接受相关性一般，换取零依赖。
- 接口已经预留了 ES 查询实现的位置。

### 4.7 outbox 表

**源码** · [V1__init.sql L89-L100](../citywalk-app/server/src/main/resources/db/migration/V1__init.sql#L89-L100)

```sql
CREATE TABLE outbox
(
    event_id     BIGINT      NOT NULL PRIMARY KEY,
    topic        VARCHAR(64) NOT NULL,
    event_key    VARCHAR(64) NOT NULL COMMENT '分区键:contentId / orderId 等',
    payload      JSON        NOT NULL,
    status       TINYINT     NOT NULL DEFAULT 0 COMMENT '0 待投递 1 已投递 2 死信',
    retry_count  INT         NOT NULL DEFAULT 0,
    created_at   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    published_at DATETIME(3) NULL,
    KEY idx_status_id (status, event_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT 'Outbox 事件表(ADR-0006,W4 接入投递器)';
```

### 4.8 高频问答

| 问题 | 回答要点 | 证据 |
|---|---|---|
| 写数据库和发消息怎么保证一致？ | 事件与业务数据在同一个本地事务里写入 outbox 表，投递器异步搬运；消息只会在事务提交之后发出 | 4.3 |
| 为什么不用两阶段提交？ | 两阶段提交提供强一致，代价是同步阻塞与协调者单点；搜索索引同步只需要最终一致 | 4.3 |
| 为什么不用 TCC？ | 每个参与方要实现 Try、Confirm、Cancel 三个接口，业务侵入大，更适合资金类强一致场景 | 4.3 |
| 为什么不用事务消息？ | 半消息加回查同样能解决双写，它与特定 MQ 绑定；Outbox 只依赖普通消息队列 | 4.3 |
| 多实例会不会重复投递？ | `SKIP LOCKED` 让各实例取到互不重叠的批次；即便重复，消费端按内容 ID 覆盖写入，结果幂等 | 4.4、4.5 |
| 为什么不用普通的 `FOR UPDATE`？ | 后到的实例会阻塞在同一个行锁上，多实例退化成串行 | 4.4 |
| 投递失败怎么办？ | 计数加一后回到待投递，5 次后转死信状态位，留给人工 | 4.4 |
| ES 挂了怎么办？ | 索引写入失败不阻塞消费；主数据在 MySQL，索引可重建，下一次变更会重写 | 4.5 |
| 状态机为什么集中管理？ | 规则只有一份，非法迁移在入口被拒绝；执行时条件更新防并发双迁 | 4.2 |

### 4.9 追问与演进

- **事务内的网络调用**（4.4）。投递器在一个带事务的方法里锁定行之后逐条发送 Kafka，行锁与事务覆盖了整批的网络等待。Kafka 不可用时单条发送的等待会拉长整批的处理时间，连续五轮后这批事件转为死信状态。项目自己的编码规范写的是「远程调用不置于事务内」。演进一步：拆成「短事务锁定并标记 → 事务外发送 → 短事务回写」，并调小生产者的 `max.block.ms`。
- **`full` profile 的启动**（4.5、4.6）。ES 索引实现要求 Spring profile 为 `full`，唯一的搜索实现标注了「非 full 才装配」，开启后缺少搜索 Bean，应用无法启动。演进一步：数据库搜索实现无条件装配，或补上 ES 查询实现后按配置切换。
- **待审内容进入索引**（4.3、4.5）。发布动作把内容置为待审并发出 `content.published`，消费者会把它写入索引。实现 ES 查询时需要按状态过滤，或在事件选择上只索引上线内容。
- **outbox 表的清理**（4.7）。已投递的行没有清理机制，表会持续增长；查询走 `(status, event_id)` 索引，性能暂不受影响。演进一步：定时归档已投递事件。
- **索引失败的补救**（4.5）。写入失败只记日志，若该内容此后没有变更，索引里会一直缺失。演进一步：失败计数加死信，或定期全量重建。

## 5. AI 助手：Java 网关与 Python Agent

**一句话**：Java 侧只做转发、超时与降级，Python 侧负责意图路由和两种编排；所有事实数据来自 Java 的只读内部接口。

### 5.1 全链路与事件协议

```text
前端 ── POST /v1/ai/chat（同步）或 GET /v1/ai/chat/stream（SSE）──▶ Java 网关
                                                                      │ X-Internal-Token
                                                                      ▼
                                                            agent-service（Python）
                                                                      │ 关键词路由
                                        ┌─────────────────────────────┴─────────────────────────────┐
                                   行程规划                                                       找店
                               ReAct 智能体（≤ 6 步）                                        翻译式：模型只产出查询条件
                               工具：search_poi、get_coupon_stock                             检索由 Java 接口执行
                                        └─────────────────────────────┬─────────────────────────────┘
                                                                      │ /internal/tools/**（只读）
                                                                      ▼
                                                                Java 业务接口
```

SSE 事件协议由 Python 产生、Java 透传：

| 事件 | data | 含义 |
|---|---|---|
| `stage` | `{"stage": "started" \| "agent" \| "done"}` | 阶段通知 |
| `token` | `{"text": "..."}` | 行程规划的逐块文本 |
| `result` | 完整结果对象 | 找店路径的一次性结果 |
| `error` | `{"ok": false, "answer": "..."}` | Python 侧异常 |
| `fallback` | 模板行程（单行 JSON） | Java 侧在上游失败时补发 |

### 5.2 意图路由

**一句话**：两个意图用关键词匹配即可区分，零延迟、零成本。

路由：

**源码** · [main.py L33-L38](../agent-service/app/main.py#L33-L38)

```python
def _route(message: str) -> str:
    """意图路由:行程类走 ReAct 多步,找店类走「翻译 + 检索」单步。"""
    itinerary_keywords = ("行程", "规划", "路线", "安排", "一天", "半天")
    if any(k in message for k in itinerary_keywords):
        return "itinerary"
    return "find_poi"
```

分发：

**源码** · [main.py L41-L49](../agent-service/app/main.py#L41-L49)

```python
async def _handle(req: ChatRequest) -> dict:
    try:
        if _route(req.message) == "itinerary":
            answer = await itinerary_agent.run(req.session_id, req.message)
            return {"ok": True, "agent": "itinerary", "answer": answer}
        data = await find_poi_agent.run(req.session_id, req.message, req.lng, req.lat)
        return {"ok": True, "agent": "find_poi", "answer": "已按你的要求找到以下地点", "data": data}
    except Exception as e:  # noqa: BLE001 - 抛给 Java 侧走模板降级
        return {"ok": False, "agent": "error", "answer": f"助手暂时不可用: {e}"}
```

**讲解**

- 消息命中「行程、规划、路线、安排、一天、半天」之一走行程规划，其余走找店。
- 两种结果统一成 `ok`、`agent`、`answer` 三个字段；异常在服务内收敛为 `ok: false` 的响应，交给 Java 侧处理。

### 5.3 翻译式找店

**一句话**：模型只把自然语言翻译成结构化查询条件，检索由确定性代码执行，模型没有生成结果的机会。

提示词：

**源码** · [find_poi_agent.py L19-L24](../agent-service/app/agents/find_poi_agent.py#L19-L24)

```python
TRANSLATE_PROMPT = """把用户的找店需求翻译成一个 JSON 对象,只输出 JSON,不要解释。
字段:
- keyword: 地点名称关键词,没有则为空字符串
- category: 品类,必须是以下之一或空字符串:咖啡/餐饮/景点/公园/书店/酒吧/购物/亲子
- radius_km: 搜索半径(公里),数字,默认 3
- price_max: 人均价格上限(元),没有则为 0"""
```

归一化：

**源码** · [find_poi_agent.py L51-L63](../agent-service/app/agents/find_poi_agent.py#L51-L63)

```python
def _normalize(query: dict) -> dict:
    category = query.get("category") or ""
    if category not in VALID_CATEGORIES:
        category = ""
    try:
        radius = float(query.get("radius_km") or 3)
    except (TypeError, ValueError):
        radius = 3.0
    return {
        "keyword": str(query.get("keyword") or ""),
        "category": category,
        "radius_km": min(max(radius, 0.5), 10.0),
    }
```

执行：

**源码** · [find_poi_agent.py L66-L90](../agent-service/app/agents/find_poi_agent.py#L66-L90)

```python
async def run(session_id: str, message: str, lng: float, lat: float) -> dict:
    # 无模型 Key 时跳过翻译,直接默认条件检索——服务仍可用(降级思维)
    query: dict[str, Any] = {}
    if settings.model_api_key != "EMPTY":
        try:
            model = _get_model()
            reply = await model(messages=[
                Msg("system", TRANSLATE_PROMPT, "system"),
                Msg("user", message, "user", session_id=session_id),
            ])
            query = _normalize(_extract_json(str(reply.content)))
        except Exception:  # noqa: BLE001 - 翻译失败走默认条件
            query = {}
    else:
        query = {"keyword": "", "category": "", "radius_km": 3.0}

    result = java_tools.search_poi(
        keyword=query["keyword"],
        category=query["category"],
        lng=lng,
        lat=lat,
        radius_km=query["radius_km"],
    )
    pois = (result.get("data") or [])[:10]
    return {"query": query, "count": len(pois), "pois": pois}
```

**讲解**

- **提示词只要求 JSON**：四个字段，品类限定在 8 个枚举值之内。
- **字段级防御**：品类不在白名单就清空；半径夹在 0.5 到 10 公里；数字解析失败回默认值 3 公里。
- **提取稳健**：模型输出常带 Markdown 代码块或前后缀，用正则取出第一个 JSON 对象，解析失败回退为空条件。
- **无 Key 也能用**：没有配置模型 Key 时跳过翻译，直接按默认条件检索。
- **输出边界**：工具返回再多，给用户最多 10 条。

### 5.4 ReAct 行程规划

**一句话**：智能体在「推理 → 调工具 → 观察结果」的循环里最多走 6 步，事实数据全部来自工具返回。

系统提示词：

**源码** · [itinerary_agent.py L21-L28](../agent-service/app/agents/itinerary_agent.py#L21-L28)

```python
SYS_PROMPT = """你是 CityWalk 的行程规划助手,为用户编排城市漫步行程。

规则(必须遵守):
1. 地点、距离、库存等事实必须来自工具调用结果,禁止编造。
2. 工具查不到的信息,明确说明「暂无数据」,不要猜。
3. 输出简洁的中文行程:分时段列出地点名、顺序、预计耗时与距离依据。
4. 若用户给出预算/人群/半径约束,在行程中体现并说明取舍。
5. 最多调用工具 {max_steps} 次,够用即止。"""
```

构建智能体：

**源码** · [itinerary_agent.py L33-L53](../agent-service/app/agents/itinerary_agent.py#L33-L53)

```python
def _build_agent() -> ReActAgent:
    toolkit = Toolkit()
    toolkit.register_tool_function(java_tools.search_poi)
    toolkit.register_tool_function(java_tools.get_coupon_stock)
    toolkit.register_tool_function(java_tools.save_itinerary)

    model = OpenAIChatModel(
        model=settings.model_name,
        api_key=settings.model_api_key,
        client_args={"base_url": settings.model_api_base},
    )
    # max_iters 限制 ReAct 循环步数,与 docs/05 §5.4 运行约束一致
    return ReActAgent(
        name="citywalk_itinerary",
        model=model,
        sys_prompt=SYS_PROMPT.format(max_steps=settings.max_agent_steps),
        memory=InMemoryMemory(),
        formatter=OpenAIChatFormatter(),
        toolkit=toolkit,
        max_iters=settings.max_agent_steps,
    )
```

**讲解**

- **工具注册**：`Toolkit` 读取函数签名与 docstring，自动生成 JSON Schema，模型据此决定调用哪个工具、传什么参数。
- **系统提示词**：地点、距离、库存必须来自工具；查不到就说明暂无数据；工具调用次数有上限。
- **步数上限**：`max_iters=6` 与提示词里的上限取自同一个配置项。
- **流式**：`streaming=True` 时逐块产出文本；旧版本不支持该参数时捕获 `TypeError`，退回整段返回。

### 5.5 工具层与事实来源

**一句话**：工具函数是对 Java 只读接口的薄封装，带内部令牌与 5 秒超时，自身不接触任何数据库。

HTTP 客户端：

**源码** · [java_tools.py L14-L18](../agent-service/app/tools/java_tools.py#L14-L18)

```python
_client = httpx.Client(
    base_url=settings.citywalk_api_base,
    headers={"X-Internal-Token": settings.internal_token},
    timeout=5.0,
)
```

POI 搜索工具：

**源码** · [java_tools.py L21-L47](../agent-service/app/tools/java_tools.py#L21-L47)

```python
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
```

**讲解**

- docstring 里的 `Args` 与 `Returns` 会进入工具 Schema，是模型理解参数语义的来源。
- 当前接通的工具是 POI 搜索与券库存；保存行程是占位实现，返回 `not-implemented-yet`。
- Python 侧的配置全部走环境变量，运行约束是最大步数 6 与总超时 20 秒：

**源码** · [config.py L14-L32](../agent-service/app/core/config.py#L14-L32)

```python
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
```

### 5.6 Java 网关：超时、流式与降级

**一句话**：同步与流式两条通道都有明确的时间预算，上游的连接失败、超时与断流都收敛成一个模板降级结果。

客户端为两条通道设置了不同的超时语义：

同步通道：

**源码** · [AgentClient.java L41-L53](../citywalk-app/module-ai/src/main/java/com/citywalk/ai/client/AgentClient.java#L41-L53)

```java
    public String chat(String sessionId, String message) {
        Map<String, String> body = Map.of("session_id", sessionId, "message", message);
        String result = webClient.post()
                .uri("/v1/agent/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(String.class)
                .timeout(timeout)
                .block(timeout);
        log.debug("agent-service 返回: {}", result);
        return result;
    }
```

流式通道：

**源码** · [AgentClient.java L60-L70](../citywalk-app/module-ai/src/main/java/com/citywalk/ai/client/AgentClient.java#L60-L70)

```java
    public Flux<ServerSentEvent<String>> streamChat(String sessionId, String message) {
        Map<String, String> body = Map.of("session_id", sessionId, "message", message);
        return webClient.post()
                .uri("/v1/agent/chat/stream")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .bodyValue(body)
                .retrieve()
                .bodyToFlux(SSE_TYPE)
                .timeout(Duration.ofSeconds(10));
    }
```

- **同步通道**：超时作用在整次调用上，20 秒。
- **流式通道**：超时作用在相邻两个事件的间隔上，10 秒；单个间隔超限即判定卡死。总预算由控制器兜底。

流式管道负责规范化事件与收敛错误：

管道：

**源码** · [AgentStreamProxy.java L24-L31](../citywalk-app/module-ai/src/main/java/com/citywalk/ai/client/AgentStreamProxy.java#L24-L31)

```java
    public Flux<ServerSentEvent<String>> pipe(String sessionId, String message) {
        return agentClient.streamChat(sessionId, message)
                .map(AgentStreamProxy::normalize)
                .onErrorResume(e -> {
                    log.warn("agent 流式调用失败,发送模板降级: {}", e.getMessage());
                    return Flux.just(fallback());
                });
    }
```

兜底事件：

**源码** · [AgentStreamProxy.java L33-L39](../citywalk-app/module-ai/src/main/java/com/citywalk/ai/client/AgentStreamProxy.java#L33-L39)

```java
    /** 兜底事件:data 压成单行(SSE 的 data 不允许裸换行) */
    public static ServerSentEvent<String> fallback() {
        return ServerSentEvent.<String>builder()
                .event("fallback")
                .data(FallbackTemplates.itinerary().replace("\n", ""))
                .build();
    }
```

控制器用 `SseEmitter` 对外推流，长连接跑在虚拟线程上：

**源码** · [AiChatController.java L51-L68](../citywalk-app/module-ai/src/main/java/com/citywalk/ai/web/AiChatController.java#L51-L68)

```java
    @GetMapping(path = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestParam String message,
                             @RequestParam(defaultValue = "default") String sessionId) {
        SseEmitter emitter = new SseEmitter(30_000L);
        Thread.ofVirtual().name("ai-sse-").start(() -> {
            try {
                agentStreamProxy.pipe(sessionId, message)
                        .doOnNext(event -> send(emitter, event))
                        .blockLast(java.time.Duration.ofSeconds(30));
            } catch (Exception e) {
                log.warn("SSE 流式链路失败,发送降级模板: {}", e.getMessage());
                sendQuietly(emitter, AgentStreamProxy.fallback());
            } finally {
                emitter.complete();
            }
        });
        return emitter;
    }
```

同步入口：

**源码** · [AiChatController.java L35-L44](../citywalk-app/module-ai/src/main/java/com/citywalk/ai/web/AiChatController.java#L35-L44)

```java
    @PostMapping("/chat")
    public ApiResponse<Map<String, String>> chat(@RequestBody ChatRequest req) {
        try {
            String answer = agentClient.chat(req.sessionId(), req.message());
            return ApiResponse.ok(Map.of("source", "agent", "answer", answer));
        } catch (Exception e) {
            log.warn("agent-service 不可用,走模板降级: {}", e.getMessage());
            return ApiResponse.ok(Map.of("source", "fallback", "answer", FallbackTemplates.itinerary()));
        }
    }
```

AI 网关的配置：

**源码** · [application.yml L45-L48](../citywalk-app/server/src/main/resources/application.yml#L45-L48)

```yaml
  ai:
    base-url: ${AGENT_BASE_URL:http://localhost:8000}
    token: ${INTERNAL_TOKEN:dev-internal-token}
    timeout-ms: 20000
```

**讲解**

- **SSE 的选择**：模型吐字是单向的服务端推送。SSE 基于普通 HTTP，过网关与代理没有障碍，浏览器端自带断线重连；双向实时场景才需要 WebSocket。
- **虚拟线程**：SSE 是长连接，每个用户占一个连接直到流结束。平台线程在等待期间会被占用，虚拟线程在阻塞时让出载体线程，大量挂起的连接成本很低。这是 Java 21 的正式特性（JEP 444）。
- **两级时间预算**：事件间隔 10 秒负责发现「卡住的流」，总预算 30 秒负责兜底。
- **多行压平**：SSE 的 data 字段不能有裸换行，规范化时把换行去掉；没有事件名的消息补默认名 `message`。
- **流式降级**：上游在任何一个位置出错，已发出的事件保留，末尾补一个 `fallback` 事件，流正常结束。
- **同步降级**：上游不可达或超时，返回 `source=fallback` 与模板行程，HTTP 状态仍是 200。

### 5.7 高频问答

| 问题 | 回答要点 | 证据 |
|---|---|---|
| 为什么 SSE 而不是 WebSocket？ | 场景是单向推送；SSE 走普通 HTTP、自带重连，实现简单 | 5.6 |
| 流卡死怎么发现？ | 事件间隔超时 10 秒加总预算 30 秒；只设总预算时，前面长时间不出字也发现不了 | 5.6 |
| 虚拟线程用在哪里？ | SSE 长连接的处理线程；Java 21 正式特性（JEP 444），阻塞时卸载载体线程 | 5.6 |
| 大模型幻觉怎么治理？ | 事实只来自只读工具接口；找店场景模型只产出查询条件；提示词硬约束「查不到就说暂无数据」；步数上限；失败转模板 | 5.3–5.5 |
| 意图识别怎么做的？ | 两个意图用关键词匹配；意图数量增长后再考虑分类模型 | 5.2 |
| 工具 Schema 怎么来？ | 注册函数后由框架读取签名与 docstring 自动生成 | 5.4、5.5 |
| AI 服务挂了用户看到什么？ | agent-service 不可达或超时时，同步接口返回模板行程，流式接口收敛成一个 fallback 事件；应用层失败的处理见 5.8 | 5.6 |
| 为什么 Java 侧不引入模型 SDK？ | 业务代码与模型细节解耦，模型依赖被限制在独立部署单元内 | 第 1 节 |

### 5.8 追问与演进

- **会话记忆的隔离**（5.4）。智能体是模块级单例，配的是不分会话的内存记忆，框架每次把全部历史拼进提示词，也没有开启记忆压缩。所有用户共享同一份对话历史，提示词随请求累积，最终会超出上下文窗口。演进一步：每个请求新建智能体，或按会话号缓存智能体并设置过期。
- **应用层失败的降级**（5.2、5.6）。模型调用出错时 Python 返回 HTTP 200 加 `ok: false`，流式接口发 `error` 事件；Java 侧没有解析这两者，模板降级只在 agent-service 不可达、超时或断流时触发，原始异常文本会原样到达用户。演进一步：Java 侧识别 `ok` 标记与 `error` 事件并转成 fallback；Python 侧对外返回概括性提示。
- **同步接口的会话号缺省**（5.6）。请求体没有 `sessionId` 时，组装请求参数会抛出空指针，被同步通道的兜底捕获后返回模板行程。README 的同步示例没有带这个字段，返回的模板来自这条路径。演进一步：缺省补 `default`，流式入口已经是这样处理的。
- **Python 入口的令牌校验**（1.4）。Java 调用 Python 时携带内部令牌，Python 入口目前没有校验逻辑。演进一步：在 FastAPI 入口加一个校验依赖。
- **总超时的落点**（5.5、5.4）。Python 配置里有 20 秒总超时，当前只有 Java 侧在强制；模型调用本身没有设置超时。演进一步：模型客户端配置超时，或在编排层加 `asyncio.wait_for`。
- **跨服务追踪**（1.5）。Java 与 Python 之间没有透传 TraceId。
- **价格上限条件**（5.3）。提示词要求模型输出 `price_max`，归一化时没有保留这个字段，Java 的搜索接口也没有价格参数。
- **同步接口的返回结构**（5.6）。Python 的整段 JSON 被原样放进 `answer` 字段，属于二次编码。演进一步：解析后只取 `answer` 与 `data`。
- **默认会话号**（5.6）。流式请求没有带 `session_id` 时，所有用户共用名为 `default` 的会话。

## 6. 公共层

### 6.1 统一返回体与全局异常

**一句话**：所有接口返回同一种结构；业务异常带错误码，未知异常只记日志、对外屏蔽细节。

返回体：

**源码** · [ApiResponse.java L20-L30](../citywalk-app/platform-common/src/main/java/com/citywalk/platform/common/api/ApiResponse.java#L20-L30)

```java
    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>("OK", "success", data, MDC.get("traceId"));
    }

    public static ApiResponse<Void> ok() {
        return ok(null);
    }

    public static <T> ApiResponse<T> error(String code, String message) {
        return new ApiResponse<>(code, message, null, MDC.get("traceId"));
    }
```

全局异常处理：

**源码** · [GlobalExceptionHandler.java L19-L40](../citywalk-app/platform-common/src/main/java/com/citywalk/platform/common/web/GlobalExceptionHandler.java#L19-L40)

```java
    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiResponse<Void>> handleBiz(BizException e) {
        log.warn("业务异常: {}", e.getMessage());
        return ResponseEntity.status(e.getErrorCode().getHttpStatus())
                .body(ApiResponse.error(e.getErrorCode().getCode(), e.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException e) {
        String details = e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + ": " + f.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return ResponseEntity.badRequest()
                .body(ApiResponse.error(ErrorCode.BAD_PARAM.getCode(), details));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnknown(Exception e) {
        log.error("未处理异常", e);
        return ResponseEntity.internalServerError()
                .body(ApiResponse.error(ErrorCode.INTERNAL_ERROR.getCode(), "服务内部错误"));
    }
```

**讲解**

- `traceId` 取自 MDC，由 TraceId 过滤器写入，每条响应都能对应到日志。
- 业务异常通过 `@RestControllerAdvice` 转成带状态码的响应；参数校验失败返回 400 与字段明细；其余异常返回 500 与固定文案。
- 错误码与 HTTP 状态的对应关系集中定义在 `ErrorCode` 枚举里。

### 6.2 用户与手机号哈希

**一句话**：手机号只存 SHA-256 哈希，固定 64 字符，适合建唯一索引做查重。

注册：

**源码** · [UserService.java L18-L32](../citywalk-app/module-user/src/main/java/com/citywalk/user/service/UserService.java#L18-L32)

```java
    public UserEntity register(String phone, String nickname, String cityCode) {
        String phoneHash = HashUtil.sha256Hex(phone);
        Long exists = userMapper.selectCount(new LambdaQueryWrapper<UserEntity>()
                .eq(UserEntity::getPhoneHash, phoneHash));
        if (exists != null && exists > 0) {
            throw new BizException("手机号已注册");
        }
        UserEntity user = new UserEntity();
        user.setPhoneHash(phoneHash);
        user.setNickname(nickname);
        user.setCityCode(cityCode);
        user.setStatus(1);
        userMapper.insert(user);
        return user;
    }
```

哈希工具：

**源码** · [HashUtil.java L14-L21](../citywalk-app/platform-common/src/main/java/com/citywalk/platform/common/util/HashUtil.java#L14-L21)

```java
    public static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
```

**讲解**

- 哈希是确定性的，同一个手机号得到同一个值，唯一索引才能生效；随机 IV 的加密密文每次不同，无法用于判重。
- 「先查后插」只是快路径，并发下真正的防线是 `phone_hash` 上的唯一索引。
- 入口用正则 `1\d{10}` 校验手机号格式。
- 学习项目从简：没有加密文列，也没有登录与鉴权，用户 ID 由调用方传入。

### 6.3 ID 生成

项目里有两套发号方式，分工如下：

| 主键 | 发号方式 | 位置 |
|---|---|---|
| 用户、POI、内容、券模板 | MyBatis-Plus 内置雪花算法（实体上标注 `IdType.ASSIGN_ID`） | 各实体类 |
| 订单 | 自研生成器，带用户基因 | `IdGenerator.nextOrderId`，见 2.9 |
| 券实例、Outbox 事件 | 自研生成器 | `IdGenerator.nextId` |

自研生成器是进程内的静态工具，没有机器位。单实例部署没有问题；横向扩到多实例之前需要加入机器号，否则不同实例可能发出相同的时间戳加序列组合。订单号相撞时，消费者会把它当作重复消息直接确认。

### 6.4 高频问答

| 问题 | 回答要点 | 证据 |
|---|---|---|
| 手机号为什么存哈希？ | 明文落库有合规风险；确定性哈希可以建唯一索引判重；生产环境可以加盐或用 HMAC 加固 | 6.2 |
| 并发注册同一个手机号会怎样？ | 预检查可能同时通过，最终由唯一索引拦住第二次插入；当前这次插入会以 500 通用错误返回，演进一步是转成业务提示 | 6.1、6.2 |
| 统一返回体和异常怎么做？ | 固定四字段返回体；全局处理器分别处理业务异常、参数校验失败与未知异常 | 6.1 |
| 雪花 ID 时钟回拨怎么办？ | 沿用上次的时间戳并继续递增序列号；序列号回绕时自旋等待下一毫秒 | 2.9 |

## 7. 工程实践：测试、压测、造数、部署

### 7.1 测试设计

**一句话**：单测验证分支逻辑，除事务边界用例会起一个最小的 Spring 容器外，全部是纯 Mockito 测试，不依赖任何中间件；中间件的真实行为交给联调与压测。

| 模块 | 数量 | 覆盖的分支 |
|---|---|---|
| module-coupon | 35 | 两条路径与降级、售罄、超限领、活动时间窗、落库兜底、重复消费、毒丸、对账四种情形、核销四道校验与 CAS 冲突、返回码映射、v1 直扣的三写与守卫、v1 事务边界（开事务、提交、回滚的调用次序） |
| module-poi | 8 | 布隆拦截、缓存命中、负缓存、抢锁回源、等待回填、Redis 异常回源、开关全关 |
| module-feed | 8 | 网格 key、命中、抢锁回填、空结果缓存、Redis 异常重算、GEO 空候选走数据库 |
| module-content | 8 | 投递成功、失败计数、空批次、发布与迁移写 Outbox、CAS 失败不写事件 |
| module-ai | 5 | 事件透传、默认事件名、多行压平、上游失败收敛为 fallback、中途断流补 fallback |
| module-user | 3 | 三条分层规则 |
| 合计 | 67 | |

Python 侧 13 个离线测试：9 个固定问句断言路由结果，另有 JSON 提取、字段归一化、无 Key 降级、Top-10 截断各一个。golden 集共 9 条用例，其中 1 条标记为在线用例，需要真实模型与服务（`GOLDEN_LIVE=1` 开启）。

一个典型的降级测试：用 mock 让 Redis 返回失败结果，断言随后走了数据库扣减。

**源码** · [CouponServiceTest.java L153-L165](../citywalk-app/module-coupon/src/test/java/com/citywalk/coupon/service/CouponServiceTest.java#L153-L165)

```java
    @Test
    @DisplayName("v2 Redis 故障:自动降级 v1,数据库直扣交给落库层")
    void claimV2RedisDownDegradesToV1() {
        givenTemplateLoaded();
        when(redisStock.tryClaim(1L, uid, 1)).thenReturn(RedisCouponStock.ClaimResult.FAILED);
        long orderId = IdGenerator.nextOrderId(uid);
        when(persistence.claimV1(template, uid)).thenReturn(orderId);

        assertThat(service("redis").claim(uid, 1L)).isEqualTo(orderId);

        verify(persistence).claimV1(template, uid);
        verify(producerProvider, never()).getIfAvailable();
    }
```

**讲解**

- **分层验证的思路**：故障场景（发送失败、Redis 异常、CAS 冲突）在真实环境里难以稳定构造，mock 可以精确触发每一个分支。
- **留给联调与压测的部分**：Lua 脚本的分支逻辑、`SKIP LOCKED` 的并发正确性、SSE 编解码属于中间件行为，当前没有自动化测试覆盖。

事务边界由单独的用例守住。`@Transactional` 依赖 Spring 代理，同类自调用会绕过代理，用 `new` 组装对象的单测覆盖不到这一点。所以这个用例起一个只开启事务管理的最小 Spring 容器（mapper 与事务管理器都是 mock），从领券入口方法打进去，断言 v1 的三次写入落在「开事务」与「提交」之间，写入失败时走「回滚」。

**源码** · [CouponV1TransactionTest.java L63-L78](../citywalk-app/module-coupon/src/test/java/com/citywalk/coupon/service/CouponV1TransactionTest.java#L63-L78)

```java
    @Test
    @DisplayName("db 模式:从 claim() 进去,v1 的三次写入包在同一个事务里")
    void v1WritesRunInsideOneTransaction() {
        startContext("db");

        couponService.claim(UID, TEMPLATE_ID);

        InOrder inOrder = inOrder(txManager, templateMapper, orderMapper, instanceMapper);
        inOrder.verify(txManager).getTransaction(any());
        inOrder.verify(templateMapper).issueOne(TEMPLATE_ID);
        inOrder.verify(orderMapper).insert(any(CouponOrderEntity.class));
        inOrder.verify(instanceMapper).insert(any(CouponInstanceEntity.class));
        inOrder.verify(txManager).commit(any());
        verify(txManager, times(1)).getTransaction(any());
        verify(txManager, never()).rollback(any());
    }
```

### 7.2 压测方法

**一句话**：同一份脚本、同一组参数，对比不同模式或不同开关下的表现；脚本与手册已就绪，数据待接入基础设施后补齐。

领券脚本给每个虚拟用户分配独立的用户 ID 段，避免「每人限领」干扰吞吐数据：

**源码** · [claim.js L43-L69](../loadtest/claim.js#L43-L69)

```javascript
export default function () {
    // 全局唯一 uid:VU 编号占高位,迭代号占低位
    const uid = __VU * 1_000_000_000 + __ITER;
    const res = http.post(`${BASE}/v1/coupons/claim`,
        JSON.stringify({ uid: uid, templateId: Number(TEMPLATE) }),
        { headers: { 'Content-Type': 'application/json' } });

    const ok = check(res, {
        'status 200': (r) => r.status === 200,
        'has orderId': (r) => r.status === 200 && r.json('data') !== null,
    });

    if (res.status === 200) {
        claimOk.add(true);
    } else {
        const msg = (res.json('message') || '') + '';
        if (msg.includes('已抢完')) {
            soldOut.add(1);    // 库存打光,符合预期
            claimOk.add(false);
        } else {
            degraded.add(1);   // 其余失败都算异常,查日志
        }
    }
    if (!ok && res.status >= 500) {
        console.warn(`5xx: ${res.status} ${res.body}`);
    }
}
```

附近推荐脚本在城市中心附近随机取点，半径 1 到 3 公里：

**源码** · [nearby.js L23-L34](../loadtest/nearby.js#L23-L34)

```javascript
export default function () {
    // ±0.02°(~2km)内随机取点
    const lng = (LNG + (Math.random() - 0.5) * 0.04).toFixed(6);
    const lat = (LAT + (Math.random() - 0.5) * 0.04).toFixed(6);
    const radius = (1 + Math.random() * 2).toFixed(1); // 1~3km

    const res = http.get(`${BASE}/v1/feed/nearby?lng=${lng}&lat=${lat}&radiusKm=${radius}&limit=20`);
    check(res, {
        'status 200': (r) => r.status === 200,
        'returns list': (r) => r.status === 200 && Array.isArray(r.json('data')),
    });
}
```

**讲解**

- **对比维度**：领券对比 `COUPON_MODE=db` 与 `redis`；附近推荐对比 `FEED_CACHE_ENABLED` 开与关。
- **观测指标**：QPS、P50 与 P99、成功领取数、售罄数，以及 MySQL 的 `Innodb_row_lock_*` 状态计数与 `sys.innodb_lock_waits`。数据库扣减路径的理论瓶颈是热点行锁，用锁等待数据坐实因果。
- **同条件原则**：同并发、同时长、同机器、同数据量，前后两轮才可比。
- **记录位置**：`loadtest/RESULTS.md`，操作步骤见 `loadtest/README.md`。

### 7.3 造数

**一句话**：一个脚本造出百万级 POI 并重建 Redis GEO 索引，数据分布贴近真实城市。

**源码** · [gen_poi.py L54-L64](../data/gen_poi.py#L54-L64)

```python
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
```

**讲解**

- 5 个城市按权重分摊（上海 28%、北京 24%、成都 18%、广州 16%、杭州 14%），在各城市中心经度 ±0.09°、纬度 ±0.08° 范围内均匀撒点，约 ±8 公里。
- 名称按「前缀 + 品类词」拼装，评分 3.0 到 5.0，人均价格按品类区间随机。
- 固定随机种子，数据可复现；每批 5000 行提交。
- `--redis` 参数重建 GEO 索引：服务端游标流式读取全表，pipeline 每批 5000 条 `GEOADD`。

### 7.4 配置与部署

**一句话**：所有中间件地址用环境变量占位，默认指向本机 docker-compose；接到外部服务器时只改变量。

**源码** · [application.yml L1-L21](../citywalk-app/server/src/main/resources/application.yml#L1-L21)

```yaml
# 所有中间件地址都用环境变量占位,默认 localhost(docker-compose 场景)。
# 接入外部服务器时只改环境变量,不改代码/配置——见 docs/infra.md 与 .env.example。
spring:
  application:
    name: citywalk-server
  datasource:
    url: jdbc:mysql://${MYSQL_HOST:localhost}:${MYSQL_PORT:3306}/${MYSQL_DB:citywalk}?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=utf8
    username: ${MYSQL_USER:root}
    password: ${MYSQL_PASSWORD:citywalk123}
    hikari:
      maximum-pool-size: 20
      minimum-idle: 5
  flyway:
    enabled: true
    locations: classpath:db/migration
  data:
    redis:
      host: ${REDIS_HOST:localhost}
      port: ${REDIS_PORT:6379}
      password: ${REDIS_PASSWORD:}
      timeout: 500ms
```

**讲解**

- **两种基础设施形态**：本机 `docker compose up -d`（MySQL、Redis、Kafka、agent-service），或把环境变量指向外部服务器，代码零改动。接入步骤见 `docs/infra.md`。
- **可选组件**：ES 放在 compose 的 `full` profile 里，默认不启动。
- **建表**：Flyway 启动时执行 `V1__init.sql`，7 张表一次建好。
- **定时任务**：对账、Outbox 投递、布隆重建都挂在启动类的 `@EnableScheduling` 上。
- **开关一览**：

| 环境变量 | 默认 | 作用 |
|---|---|---|
| `COUPON_MODE` | `redis` | 设为 `db` 时走数据库扣减路径 |
| `COUPON_KAFKA_ENABLED` | `true` | 关闭后预扣成功直接同步落库 |
| `POI_CACHE_ENABLED`、`FEED_CACHE_ENABLED` | `true` | 关闭后回到无缓存路径，用于对比压测 |
| `INTERNAL_TOKEN` | `dev-internal-token` | 内部接口令牌 |
| `AGENT_BASE_URL` | `http://localhost:8000` | agent-service 地址 |
| `MODEL_API_BASE`、`MODEL_API_KEY`、`MODEL_NAME` | DashScope 兼容端点、`EMPTY`、`qwen-plus` | Python 侧模型配置 |

### 7.5 接口一览

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/v1/users/register` | 注册 |
| GET | `/v1/users/{uid}` | 用户信息 |
| POST | `/v1/pois` | 新建 POI（同步写 GEO 与布隆） |
| GET | `/v1/pois/{poiId}` | POI 详情，走缓存三件套 |
| GET | `/v1/pois` | 按城市分页 |
| GET | `/v1/feed/nearby` | 附近推荐 |
| POST | `/v1/contents` | 发布内容 |
| POST | `/v1/contents/{contentId}/status` | 状态迁移，请求体为 `{"target": 状态码}` |
| GET | `/v1/contents/{contentId}` | 内容详情 |
| GET | `/v1/contents/search?keyword=` | 搜索 |
| POST | `/v1/coupons/templates` | 创建券模板（创建即预热库存） |
| GET | `/v1/coupons/templates` | 模板列表 |
| POST | `/v1/coupons/claim` | 领券 |
| POST | `/v1/coupons/verify` | 核销 |
| POST | `/v1/ai/chat` | AI 同步问答 |
| GET | `/v1/ai/chat/stream` | AI 流式问答（SSE） |
| GET | `/internal/tools/poi/search`、`/internal/tools/poi/{poiId}`、`/internal/tools/coupon/{templateId}/stock` | 内部工具接口，需要令牌 |
| GET | `/health`（端口 8000） | agent-service 健康检查 |

### 7.6 运行与验证

前置条件：JDK 21、Maven 3.9 以上、Python 3.10 以上。

```bash
# 1. 起中间件
docker compose up -d

# 2. 启动 Java 单体（Flyway 自动建表）
cd citywalk-app && mvn -pl server -am spring-boot:run

# 3. 造数并重建 GEO 索引
pip install -r data/requirements.txt
python data/gen_poi.py --count 1000000 --redis

# 4. 验证
curl 'http://localhost:8080/v1/feed/nearby?lng=121.4737&lat=31.2304&radiusKm=3&limit=5'
curl -X POST http://localhost:8080/v1/coupons/templates -H 'Content-Type: application/json' \
  -d '{"poiId":1,"title":"满100减20","discount":2000,"threshold":10000,"totalStock":1000}'
curl -X POST http://localhost:8080/v1/coupons/claim -H 'Content-Type: application/json' \
  -d '{"uid":12345,"templateId":<上一步返回的模板ID>}'

# 5. 测试
cd citywalk-app && mvn test
cd agent-service && pip install -e ".[dev]" && pytest tests/test_offline.py
```

## 8. 速记：数字表与追问链

### 8.1 数字表

| 项 | 值 | 出处 |
|---|---|---|
| 部署单元 | 2 个：Java 单体、Python agent-service | — |
| Maven 模块 | 8 个：公共层、6 个业务模块、启动模块 | 根 POM |
| Lua 预扣 | 三把 key；限领计数 7 天过期；返回码 `>=0`、`-1`、`-2`、`-3` | coupon_claim.lua |
| 领券生产者 | 同步等待 3000 ms；`acks: all` | application.yml |
| 对账 | 周期 5 分钟，首次延迟 60 秒 | application.yml |
| 订单号 | 基因 14 位（`uid % 10000`）左移 49 位，时间戳 37 位，序列 12 位 | IdGenerator |
| GEO 候选上限 | 200 | NearbyService |
| 排序 | 评分² × exp(-距离 / 2000 m) | RuleRankService |
| 结果缓存 | 网格约 100 m、半径 0.5 km 一档；TTL 30 + 0~10 秒；锁 2 秒；等待 300 ms，每 50 ms 轮询 | NearbyResultCache |
| 详情缓存 | TTL 300 + 0~60 秒；负缓存 60 秒；锁 3 秒；等待 500 ms | PoiDetailCache |
| 布隆 | 1000 万位、k = 3、SHA-256 双重散列；每 10 分钟重建，每页 5000 | RedisBloomFilter |
| 数据库兜底 | 取 `limit × 5` 行 | PoiService |
| Outbox | 每 1 秒一轮、每批 100 条、单条等待 1 秒、5 次后死信 | OutboxPublisher |
| AI | ReAct 最多 6 步；同步 20 秒；流式间隔 10 秒、总预算 30 秒；工具 HTTP 5 秒 | config.py、AgentClient |
| 测试 | Java 67 个、Python 离线 13 个、golden 9 条（在线 1 条） | surefire 报告、pytest |
| 连接池 | Hikari 最大 20 | application.yml |
| 造数 | 5 城，经度 ±0.09°、纬度 ±0.08°，每批 5000 | gen_poi.py |

### 8.2 追问链

每条链模拟面试官顺着上一问往下追的路径，箭头后面是可以直接说出口的回答。

**领券 · 防超卖**

1. 怎么防超卖 → 判断与扣减在同一段 Lua 脚本里完成。
2. 脚本为什么原子 → Redis 命令执行是单线程的，脚本作为整体执行。
3. 为什么不用两条命令 → 两条命令之间可以插入其他客户端的命令。
4. 脚本执行很慢会怎样 → 阻塞整个 Redis，所以脚本只做常数次操作。
5. 脚本中途失败呢 → 已执行的写命令会保留，所以失败分支手动把计数减回去。
6. Redis 挂了呢 → 调用层收敛成失败结果，入口改走数据库扣减路径。

**领券 · 消息可靠性**

1. Redis 扣完、Kafka 挂了，单子丢吗 → 同步等确认，失败后当前请求同步落库。
2. 消息重复怎么办 → 订单主键，重复消息插入失败后直接确认。
3. 为什么在事务外捕获主键冲突 → 事务内捕获后正常返回，会在提交时抛出只能回滚的异常。
4. 消费失败怎么办 → 数据库异常向上抛出由容器重试，计数由对账校正。
5. 对账怎么判断以谁为准 → 看差异方向：Redis 少说明数据库落后，Redis 多说明数据库是账本。
6. 对账时消息还在积压怎么办 → 当前实现会在消费追上后重复计数，改进方向是先确认消费组滞后为零（见 2.12）。

**附近推荐**

1. GEO 的原理 → 经纬度编码成 52 位整数作为有序集合的 score，粗筛加精算。
2. 候选取多少 → 距离最近的 200 个。
3. 缓存 key 怎么设计 → 坐标归到约 100 米网格，半径归到 0.5 公里档。
4. 热点过期怎么办 → `SETNX` 抢锁，一个线程回源，其余短等。
5. 等不到怎么办 → 超时后自己计算，可用性优先。
6. 布隆为什么能挡穿透 → 「一定不存在」的判定不会错，误判只会多查一次数据库。
7. 布隆怎么更新 → 写路径增量置位，每 10 分钟暂存 key 加 `RENAME` 全量重建。

**内容 · Outbox**

1. 双写怎么保证一致 → 事件与业务数据同一个事务写入 outbox 表。
2. 多实例会不会重复投递 → `SKIP LOCKED` 让各实例取到互不重叠的批次。
3. 真的重复了怎么办 → 消费端按内容 ID 覆盖写入，幂等。
4. 投递一直失败 → 5 次后转死信状态位，留给人工。
5. Kafka 不可达时投递器会怎样 → 事务与行锁会覆盖整批的等待时间，改进方向是把发送移到事务外（见 4.9）。

**AI 助手**

1. 为什么 SSE → 单向推送，普通 HTTP，自带重连。
2. 流卡死怎么发现 → 事件间隔 10 秒加总预算 30 秒。
3. 虚拟线程为什么适合 → 阻塞时让出载体线程，长连接成本低。
4. 幻觉怎么治 → 事实只来自工具，找店场景模型只产出查询条件。
5. 模型调用失败用户看到什么 → 当前原样返回 Python 的错误文本，改进方向是转成模板（见 5.8）。
6. 会话记忆怎么管 → 当前是全局共享的内存记忆，改进方向是按会话隔离（见 5.8）。

## 9. 已知留白与演进清单

按对正确性与演示效果的影响排序。「现状」一栏描述代码当前的行为，被追问时可以如实说明，再给出演进方向。

| # | 位置 | 现状 | 演进方向 |
|---|---|---|---|
| 1 | AI · 会话记忆（5.4） | 智能体单例共享一份内存记忆，历史跨用户累积，最终超出上下文窗口 | 每请求新建智能体，或按会话缓存并设过期 |
| 2 | 领券 · 对账与消费进度（2.7） | 消费积压时回补与随后的消费落库重复累计，最终少发 | 对账前确认消费组滞后为零；以订单行数为准 |
| 3 | AI · 应用层失败（5.2、5.6） | Python 返回 `ok: false` 或 `error` 事件时，Java 原样转发，模板降级不触发 | Java 识别后转 fallback；Python 返回概括性提示 |
| 4 | AI · 入口令牌（1.4） | Python 入口未校验内部令牌 | FastAPI 依赖校验 |
| 5 | 内容 · `full` profile（4.5、4.6） | 开启后缺少搜索 Bean，应用无法启动 | 数据库搜索实现无条件装配，或补 ES 查询 |
| 6 | 内容 · 投递器事务（4.4） | 事务与行锁覆盖整批 Kafka 发送 | 锁定与回写拆成短事务，发送放在事务外 |
| 7 | 领券 · 降级期限领（2.4） | 数据库扣减路径不校验每人限领 | 降级路径补订单表计数校验 |
| 8 | POI · 包围盒（3.3） | 行数上限作用在过滤之前，结果稀少且偏远 | 条件下推 SQL，按距离排序 |
| 9 | 领券 · Redis Cluster（2.3） | Lua 的三把 key 没有共同的 hash tag | 带标签的 key 命名 |
| 10 | 领券 · 消费重试（2.6） | 默认重试策略，无退避与死信 Topic | 带退避的错误处理器与死信发布器 |
| 11 | AI · 同步接口会话号（5.6） | 缺少 `sessionId` 时抛空指针，被兜底转成模板 | 缺省补 `default` |
| 12 | AI · 总超时（5.4、5.5） | Python 侧未强制总超时，模型调用无超时 | 模型客户端配置超时 |
| 13 | 公共 · ID 生成（6.3） | 自研生成器没有机器位 | 多实例部署前加入机器号 |
| 14 | 附近 · 候选截断（3.2） | 只取最近 200 个，评分作用范围小 | 分档多路召回 |
| 15 | 架构 · 架构测试（1.2） | 仅 user 模块有测试类 | 各模块补齐 |
| 16 | 附近 · 缓存解码（3.5、3.6） | 解码失败返回空列表或「不存在」 | 删除 key 后回源 |
| 17 | 内容 · 索引范围（4.3、4.5） | 待审内容进入索引 | 查询按状态过滤，或只索引上线内容 |
| 18 | 领券 · 生产者阻塞上限（2.5） | `max.block.ms` 为默认值 | 调小并纳入超时预算 |
| 19 | AI · 价格条件（5.3） | `price_max` 未保留 | 归一化保留并扩展搜索接口 |
| 20 | 内容 · outbox 清理（4.7） | 已投递的行没有清理 | 定时归档 |
| 21 | 公共 · 注册并发（6.2） | 撞唯一索引返回 500 | 转为业务提示 |
| 22 | 附近 · GEO 补偿（3.2） | GEO 写失败只记日志 | 定时对比并补齐 |
| 23 | 公共 · 跨服务 TraceId（1.5） | Java 与 Python 之间未透传 | 双向转发请求头 |
| 24 | 附近 · 布隆写入（3.7） | 逐位写入，未使用 pipeline | pipeline 批量写入 |
