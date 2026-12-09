# CityWalk Web (Vue 3 + TypeScript)

CityWalk 的响应式 Web 前端，兼容桌面端（侧边栏 + 多列网格）与移动端（顶部紧凑栏 + 底部安全区 Tab 栏）。

## 功能覆盖

- **附近探索 (`/`)**：对接 `GET /v1/feed/nearby`、`GET /v1/pois/{id}`、`POST /v1/pois`，支持城市地标切换、浏览器 GPS 定位、半径/类目筛选与详情抽屉。
- **优惠抢券 (`/coupons`)**：对接 `GET/POST /v1/coupons/templates`、`POST /v1/coupons/claim`、`POST /v1/coupons/verify`，展示库存进度条、抢券订单记录与商户核销台。
- **城市笔记 (`/contents`)**：对接 `GET /v1/contents/search`、`POST /v1/contents`、`POST /v1/contents/{id}/status`，支持发布笔记与 CAS 审核状态机交互流转。
- **AI 行程向导 (`/ai`)**：对接 `GET /v1/ai/chat/stream`（SSE 逐 Token 流式渲染与降级提示）与 `POST /v1/ai/chat`（同步模式）。
- **我的账号 (`/profile`)**：对接 `POST /v1/users/register`、`GET /v1/users/{uid}`，本地持久化当前 UID 并全站联动。

## 本地运行

```bash
cd citywalk-web
npm install
npm run dev
```

开发服务器默认运行在 `http://localhost:5173`，通过 Vite Proxy 自动将 `/v1/**` 转发至 `http://localhost:8080`（可通过 `VITE_API_TARGET` 覆盖）。
