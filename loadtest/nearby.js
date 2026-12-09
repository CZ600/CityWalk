// 附近feed压测(W3/W5):验证 Redis GEO 主路径吞吐 + 缓存命中后的 P99。
// 坐标围绕城市中心随机游走,模拟真实用户分布。
//
// 用法:
//   k6 run -e BASE=http://localhost:8080 -e LNG=121.4737 -e LAT=31.2304 -e VUS=100 -e DURATION=60s nearby.js
import http from 'k6/http';
import { check } from 'k6';

const BASE = __ENV.BASE || 'http://localhost:8080';
const LNG = parseFloat(__ENV.LNG || '121.4737'); // 上海人民广场
const LAT = parseFloat(__ENV.LAT || '31.2304');

export const options = {
    scenarios: {
        nearby: {
            executor: 'constant-vus',
            vus: Number(__ENV.VUS || 100),
            duration: __ENV.DURATION || '60s',
        },
    },
};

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
