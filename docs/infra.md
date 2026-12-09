# 基础设施接入指南

两套部署形态,代码零改动,只动环境变量:

| 形态 | 适用 | 中间件来源 |
| --- | --- | --- |
| (a) 本机 docker-compose | 日常开发、单机演示 | `docker compose up -d` |
| (b) **外部服务器中间件** | 本机无 Docker / 复用已有服务 | 环境变量指过去 |

## 一、外部服务器接入(形态 b)

所有连接都从环境变量读,默认值是 localhost(见
`citywalk-app/server/src/main/resources/application.yml` 与 `.env.example`)。

```bash
# 1. 在服务器上准备(一次性,已有服务则跳过)
#    MySQL:建库
mysql -h <服务器> -uroot -p -e "CREATE DATABASE citywalk DEFAULT CHARSET utf8mb4;"
#    Redis / Kafka:确认可达与密码(如有)
#    Kafka 注意:advertised.listeners 必须是客户端可达地址,否则 metadata 握手后仍连不上

# 2. 本机导出环境变量(Git Bash / WSL)
export MYSQL_HOST=10.0.0.10 MYSQL_PASSWORD=<真实密码>
export REDIS_HOST=10.0.0.10 REDIS_PASSWORD=<密码或留空>
export KAFKA_BOOTSTRAP=10.0.0.10:9092

# 3. 正常启动,Flyway 会自动在目标库建表
cd citywalk-app && mvn -pl server -am spring-boot:run

# 4. 造数同样指过去
python data/gen_poi.py --count 1000000 \
  --host $MYSQL_HOST --password $MYSQL_PASSWORD --redis --redis-host $REDIS_HOST

# 5. agent-service(可选,也可以继续 docker 跑或本机跑)
cd agent-service
pip install -e .
CITYWALK_API_BASE=http://<Java机器地址>:8080 uvicorn app.main:app --port 8000
```

Windows PowerShell 环境变量写法:`$env:MYSQL_HOST="10.0.0.10"`。

### 连不上怎么排查(顺序)

1. `telnet <host> <port>` / `Test-NetConnection` —— 网络层通不通(防火墙/安全组)。
2. MySQL:`mysql -h $MYSQL_HOST -u root -p` —— 账号、`bind-address`、`caching_sha2_password`
   (URL 已带 `allowPublicKeyRetrieval=true`)。
3. Redis:`redis-cli -h $REDIS_HOST ping` —— 有密码时必须设 `REDIS_PASSWORD`。
4. Kafka:端口通但仍超时 → 九成是 `advertised.listeners` 返回了内网地址,
   在服务器 `server.properties` 里改成客户端可达地址。
5. 起服务后看日志:`mvn ... spring-boot:run` 时 Flyway 连库失败会在 30 秒内报错。

## 二、本机 docker-compose(形态 a)

```bash
docker compose up -d            # mysql redis kafka agent-service
docker compose --profile full up -d   # 追加 ES(W4 搜索)
```

Java 侧默认 localhost 即容器映射端口,无需环境变量。

## 三、各组件版本与关键配置

| 组件 | 版本 | 备注 |
| --- | --- | --- |
| MySQL | 8.0 | SKIP LOCKED(W4 outbox)要求 8.0+ |
| Redis | 7 | GEO / Lua / Bitmap(bloom) |
| Kafka | 3.9 KRaft | 单节点,无 ZooKeeper |
| ES | 8.15 | 仅 profile=full;无鉴权(内网演示) |

## 四、压测时环境要求

见 [loadtest/README.md](../loadtest/README.md)。v1/v2 对比必须在同一套中间件上跑,
否则行锁/网络差异会污染数据。
