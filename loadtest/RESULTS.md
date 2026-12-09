# 压测结果记录(模板)

> 待基础设施接入(外部服务器/docker)后逐轮填写。每轮必须同条件:
> 同 VUS、同 DURATION、同机器、同数据量——否则对比无效。

## 机器与环境

| 项 | 值 |
| --- | --- |
| 压测机 | (填写:CPU/内存/网络) |
| 服务部署 | (填写:本机 / 服务器,Java 参数) |
| MySQL / Redis / Kafka | (填写:版本与部署位置) |
| k6 版本 | (填写) |

## W2 领券:claim.js(VUS=200, DURATION=60s)

| 指标 | v1(COUPON_MODE=db) | v2(COUPON_MODE=redis) | 变化 |
| --- | --- | --- | --- |
| QPS(http_reqs/duration) | 待填 | 待填 | |
| P50(ms) | 待填 | 待填 | |
| P99(ms) | 待填 | 待填 | |
| 成功领取数 | 待填 | 待填 | |
| 售罄数 | 待填 | 待填 | |
| 异常失败数(应为0) | 待填 | 待填 | |
| Innodb_row_lock_waits 差值 | 待填 | 待填 | |
| Innodb_row_lock_time_avg 差值 | 待填 | 待填 | |
| 压测结束5min后库存一致性 | 待填 | 待填 | |

**现场证据**(粘 SQL 输出 / 截图说明):
- v1 sys.innodb_lock_waits 捕获记录:
- v2 消费组 Lag:
- 对账任务日志:

## W3 附近feed:nearby.js(VUS=100, DURATION=60s)

| 指标 | 无缓存 | 有缓存 | 变化 |
| --- | --- | --- | --- |
| QPS | 待填 | 待填 | |
| P50 / P99(ms) | 待填 / 待填 | 待填 / 待填 | |
| Redis 命中率(日志) | - | 待填 | |

## 结论一句话(面试口径)

(待填,例:v1 热点行锁使 P99 达 XX ms、QPS 卡在 X;v2 把写路径移到 Redis+Kafka 后
P99 降到 X ms、QPS 提升 X 倍,代价是 X 秒内的最终一致,由 5 分钟对账兜底。)
