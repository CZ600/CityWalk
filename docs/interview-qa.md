# CityWalk 面试问答手册

> 用法:每题先看「一句话答案」能不能脱口而出,再看「深挖点」准备好追问。
> 所有回答都落在真实代码上——面试官打开仓库就能对上号。

## 0. 项目一句话

「CityWalk,附近 3 公里的去处推荐:内容、路线、券。Java 模块化单体 + Python
AgentScope 智能助手两个部署单元;单机可跑,每个性能结论都有压测数据。」

---

## 1. 架构(module-user / 整体)

**Q1 为什么是模块化单体而不是微服务?**
- 一句话:业务不确定性高、团队规模小,微服务的分布式代价(网络故障、数据一致性、
  部署运维)此刻全是成本没有收益;模块化单体用 Maven 模块 + ArchUnit 把边界做实,
  拆分成本前置为零。
- 深挖:拆分触发条件量化(单域 QPS > 2000 / 单表 > 2000 万,ADR-0001);
  ArchUnit 规则怎么强制(domain 不依赖 web、web 不碰 mapper),见
  `platform-common/arch/ModuleArchRules.java`;拆的时候沿模块边界切割。

**Q2 模块间怎么防止腐化成大泥球?**
- 编译期依赖 + ArchUnit 测试双保险:跨模块只允许 service/domain 层交互
  (module-feed 依赖 module-poi 的 PoiService,不 import 它的 mapper)。
- 追问「为什么不用 SPI/事件解耦」:当前只有 7 个模块,显式依赖比事件网状更容易读;
  content→Kafka(Outbox)已经是事件解耦的试点,第二场景出现再推广。

## 2. 领券(module-coupon,主战场)

**Q3 怎么防止超卖?**
- 一句话:库存扣减与限领判断收进一个 Lua 脚本,Redis 单线程执行天然串行,
  两步变一步原子操作。
- 证据:`module-coupon/src/main/resources/lua/coupon_claim.lua` + `RedisCouponStock`。
- 深挖:为什么不用 `DECR` + `SISMEMBER` 两条命令(两命令间可穿插其他客户端);
  为什么不用分布式锁(锁粒度大、有锁等待);脚本失败回滚(INCR 后 DECR)。

**Q4 v1 有什么问题?为什么要保留?**
- v1 是 DB 守卫式行扣(`UPDATE ... WHERE issued_stock < total_stock`),所有并发
  排在同一行的行锁后面,QPS 被锁等待钉死——保留它是为了压测基线:
  `COUPON_MODE=db` 一键切回,同一脚本对比(ADR-0007)。
- 证据:loadtest/README.md 的 `sys.innodb_lock_waits` 捕获步骤 + RESULTS.md。

**Q5 Redis 扣了,Kafka 挂了,单子会丢吗?**
- 不会:producer.send 同步 get(timeout),失败立即在同一请求线程同步落库
  (`CouponService.claimV2` 兜底分支)。不丢单优先于极限吞吐。
- 深挖:那 Kafka 发送成功但 ACK 超时呢?→ 可能重复落库,靠 order_id 主键 +
  DuplicateKeyException 幂等 ACK(`CouponClaimConsumer`)。

**Q6 消费者怎么保证幂等?**
- at-least-once 语义下重复不可避免;落库三写(order/instance/issued_stock)在
  一个事务里,重复 insert 撞 order_id 主键 → 捕获 DuplicateKeyException 记日志
  正常返回(ACK),消息不重投不阻塞分区。

**Q7 为什么要对账任务?**
- 异步链路(Redis 预扣 → Kafka → DB)最终一致必须有兜底,否则 P99 好看、资损出现。
- 规则三态:Redis 剩余 < DB 剩余 → Kafka 滞后,以 Redis 为准回补 DB;
  Redis > DB → Redis 被误重置或 v1 降级直写,以 DB(持久账本)修 Redis;
  无 key → 预热。见 `CouponReconcileTask`(5 分钟周期)。

**Q8 订单号为什么要埋 uid 基因?**
- order_id = uid 基因(14bit) << 49 | 时间戳 << 12 | 序列号;
  未来分库分表按 uid 路由时,用户查单与运营按 order_id 反查都能定位到单库,
  不需要广播。当下零成本,触发条件到了直接切(拆分缝)。
- 证据:`platform-common/id/IdGenerator.java`。

**Q9 核销怎么防并发双花?**
- 券码查询(有效性/门店/过期三重校验)之后,CAS 更新
  `UPDATE ... SET status=2 WHERE coupon_id=? AND status=1`,两个并发请求只有一个
  影响行数为 1,另一个拿到「核销冲突」。见 `CouponService.verify`。

## 3. 附近feed(module-feed / module-poi)

**Q10 Redis GEO 的原理?为什么选它?**
- GEO 底层是 geohash 编码成 zset 的 score(52bit 整数),GEORADIUS 按
  编码前缀圈定候选再精确过滤——一次命令拿到 id + 距离,免内存计算。
- 深挖:为什么不用 MySQL 空间索引( bbox 兜底在用:idx_lng_lat + 内存精筛);
  为什么不上 H3/PostGIS(ADR-0002:单机量级 GEO 够用,换的成本被接口隔离)。

**Q11 缓存穿透/击穿/雪崩分别怎么处理?**
- 穿透:布隆过滤器(Redis bitmap,双重散列 k=3,误判 ~1.7% 只多查一次 DB)
  + 负缓存(DB 也没有 → 写 60s 占位符)。`poi/cache/RedisBloomFilter`、`PoiDetailCache`。
- 击穿:SETNX 抢锁单飞回源,其余线程 50ms 轮询等回填,超时自己回源(可用性优先)。
- 雪崩:TTL = base + 随机抖动(详情 300+60s,feed 30+10s),错开过期波峰。
- feed 侧的网格化 key(经纬度 3 位小数 ≈100m、半径 0.5km 档)让连续坐标有命中率,
  空结果(无人区)也缓存。

**Q12 布隆过滤器为什么能重建不停服?**
- 全量扫 poi_id 写 staging 位图 → RENAME 原子换 key,读方永远看到完整位图;
  新建 POI 增量 add,全量重建 10 分钟兜底。见 `BloomWarmupTask`。

**Q13 排序公式是什么?怎么演进到学习排序?**
- v1:score = rating² × exp(-distance/2000),距离指数衰减,零依赖冷启动可用;
- RankService 是接口缝:换 LightGBM 只动 Bean,调用方零改动(ADR-0003)。

## 4. 内容(module-content)

**Q14 为什么用 Outbox 而不是事务里直接发 Kafka?**
- 事务内发消息:提交前宕机 → 消息已发出但数据回滚(幻影事件);提交后发:发失败 →
  事件丢。Outbox 把事件与业务写进同一事务,投递器异步搬运,双写不一致消失(ADR-0006)。
- 证据:`ContentService.writeOutbox`(同事务 insert)+ `OutboxPublisher`(搬运)。

**Q15 多实例部署时 Outbox 会不会重复投递?**
- `SELECT ... FOR UPDATE SKIP LOCKED`:实例间锁到的行互不重叠,天然分片;
  即便极端情况重复投递,消费端按 contentId 覆盖索引(PUT /content/_doc/{id}),幂等。
- 追问「为什么不用普通 FOR UPDATE」:会把投递器串行化成单点,SKIP LOCKED 跳过
  被锁行互不等待(MySQL 8.0+)。

**Q16 内容状态机为什么集中管理?**
- 迁移规则集中在 `ContentStatus.TRANSITIONS`,非法迁移直接拒绝;执行时
  CAS(`WHERE audit_status = 期望值`)防并发双迁。审核合规不允许旁路。

## 5. AI 子系统(module-ai + agent-service)

**Q17 为什么不用 Spring AI?**
- 面试官想听的是选型理由而不是框架黑话:AgentScope 的 ReAct/Toolkit/Memory 是
  原生异步 Python 生态,工具 Schema 从 docstring 自动生成;Java 侧只需要 HTTP+SSE
  薄网关,把 AI 能力隔离在独立部署单元,模型故障半径被 InternalToken + 超时 + 模板
  降级三件套圈死(ADR-0009)。
- 代价也直说:跨语言运维多一个单元,团队没有 Python 经验时是负担。

**Q18 Agent 幻觉怎么治?**
- 架构级:事实(POI/库存/距离)只能来自 `/internal/tools/**` 只读接口,系统提示词
  硬约束「查不到就说不确定」;find_poi 干脆不给生成空间——模型只输出查询条件,
  结果由检索决定(翻译式 Agent)。
- 工程级:max_iters=6、20s 超时、失败走静态模板,坏答案不如没有答案。

**Q19 流式输出链路?**
- Python:ReActAgent streaming=True → async for 逐块 yield,SSE event=token;
  旧版 TypeError 回退整段。Java:WebClient bodyToFlux(ServerSentEvent) →
  AgentStreamProxy(透传/压平多行/错误收敛为 fallback 事件)→ SseEmitter,
  虚拟线程承载长连接。间隔超时 10s 防卡死流。

## 6. 工程

**Q20 单测怎么设计的?为什么不用 Testcontainers 全家桶?**
- 分层:业务分支(降级/幂等/对账三态/CAS 冲突)用 Mockito 纯单测,秒级可跑;
  中间件真实行为(锁、Lua 原子性、SSE 编解码)交给压测与联调环境——
  「单测验证逻辑,压测验证性能,各管一段」。
- 数据:Java 67 个单测(user 3 + coupon 35 + poi 8 + content 8 + feed 8 + ai 5),
  Python 13 个离线 + golden 在线集(默认 skip,GOLDEN_LIVE=1 开)。

**Q21 如果流量涨 100 倍,先动哪里?**
- 有量化路径:单域 QPS>2000 → 该模块拆服务(ADR-0001);单表>2000 万 → 按
  uid 基因分库分表;feed 召回先扩 Redis 只读副本;排序换 LightGBM(接口已留)。
- 每一步都有触发条件,而不是「都上微服务」。

---

## 附:证据清单(面试前自查)

| 主张 | 证据位置 |
| --- | --- |
| v1 热点行锁 | loadtest/README.md §2 + RESULTS.md(待跑数据) |
| Lua 原子预扣 | lua/coupon_claim.lua + RedisCouponStockTest |
| 幂等消费 | CouponClaimConsumerTest |
| 对账三态 | CouponReconcileTaskTest |
| 缓存三件套 | PoiDetailCacheTest / NearbyResultCacheTest |
| Outbox 一致性 | ContentServiceOutboxTest / OutboxPublisherTest |
| SSE 降级 | AgentStreamProxyTest |
| 模块边界 | 各模块 ArchTest(3 规则 × 模块) |
| AI 事实约束 | agent-service SYS_PROMPT + golden_cases.jsonl |
