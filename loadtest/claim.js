// 领券压测(W2):同一脚本打 v1 与 v2 —— 服务端用 COUPON_MODE=db / redis 切换,
// k6 侧零改动,保证前后数据可比(同接口、同并发、同时长)。
//
// 用法:
//   k6 run -e BASE=http://localhost:8080 -e TEMPLATE=1 -e VUS=200 -e DURATION=60s claim.js
//
// 产出(dashboard summary):
//   http_req_duration p(99)      ← 主指标:v1 会在热点行锁上排队,P99 尖刺
//   http_reqs / duration         ← 实际 QPS
//   claim_sold_out               ← 售罄后预期出现,不是错误
//   claim_ok_rate                ← 成功领取占比
import http from 'k6/http';
import crypto from 'k6/crypto';
import encoding from 'k6/encoding';
import { Counter, Rate } from 'k6/metrics';
import { check } from 'k6';

const BASE = __ENV.BASE || 'http://localhost:8080';
const TEMPLATE = __ENV.TEMPLATE || '1';
const JWT_SECRET = __ENV.JWT_SECRET || 'citywalk-dev-jwt-secret-please-change-in-prod-32bytes';

const claimOk = new Rate('claim_ok');
const soldOut = new Counter('claim_sold_out');
const degraded = new Counter('claim_degraded'); // 业务失败(未开始/超限等),压测中应为 0

function b64url(str) {
    return encoding.b64encode(str, 'rawurl');
}

function signJwt(uid) {
    const now = Math.floor(Date.now() / 1000);
    const header = b64url(JSON.stringify({ alg: 'HS256', typ: 'JWT' }));
    const payload = b64url(JSON.stringify({
        sub: String(uid),
        uid: uid,
        role: 'USER',
        iat: now,
        exp: now + 3600,
    }));
    const signingInput = `${header}.${payload}`;
    const sig = crypto.hmac('sha256', JWT_SECRET, signingInput, 'base64rawurl');
    return `${signingInput}.${sig}`;
}

// 每个虚拟用户拿到独立 uid 段,避免「每人限领」误伤吞吐数据;
// uid = 场景内全局唯一,模拟真实抢券人群。
export const options = {
    scenarios: {
        claim: {
            executor: 'ramping-vus',
            startVUs: 0,
            stages: [
                { duration: '10s', target: Number(__ENV.VUS || 200) },  // 爬坡,模拟开抢瞬间
                { duration: __ENV.DURATION || '60s', target: Number(__ENV.VUS || 200) },
                { duration: '5s', target: 0 },
            ],
            gracefulRampDown: '5s',
        },
    },
    thresholds: {
        // 阈值故意不设卡口:这是测量实验,不是 CI 门禁
    },
};

export default function () {
    // 全局唯一 uid:VU 编号占高位,迭代号占低位
    const uid = __VU * 1_000_000_000 + __ITER;
    const token = signJwt(uid);
    const res = http.post(`${BASE}/v1/coupons/claim`,
        JSON.stringify({ templateId: Number(TEMPLATE) }),
        {
            headers: {
                'Content-Type': 'application/json',
                'Authorization': `Bearer ${token}`,
            },
        });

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
