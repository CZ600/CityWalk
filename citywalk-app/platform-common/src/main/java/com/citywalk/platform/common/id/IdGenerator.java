package com.citywalk.platform.common.id;

/**
 * 雪花 ID + 订单号 uid 基因(docs/04 §3.1)。
 *
 * 基因法的意义:订单号内嵌 uid 后 4 位。分库分表时,用户查自己的订单可根据 uid 直接路由到目标库,
 * 运营按 order_id 查询同样可反解基因定位——两侧都不需要全路由广播。
 * 这是「为未来分库分表预留的缝」:当下零成本,触发条件到了(单表 > 2000 万)直接切换。
 */
public final class IdGenerator {

    private IdGenerator() {
    }

    private static final long TWEPOCH = 1735689600000L; // 2025-01-01
    private static final long SEQ_MASK = 0xFFF;         // 12 bit 序列号
    private static final long GENE_SHIFT = 49;          // 基因位移:14 bit
    private static final long GENE_MASK = 0x3FFF;

    private static long lastTs = 0L;
    private static long seq = 0L;

    /** 通用雪花 ID */
    public static long nextId() {
        return timestampSeq();
    }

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
}
