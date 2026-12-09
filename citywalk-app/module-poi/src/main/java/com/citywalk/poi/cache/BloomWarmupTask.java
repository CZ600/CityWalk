package com.citywalk.poi.cache;

import com.citywalk.poi.config.PoiCacheProperties;
import com.citywalk.poi.mapper.PoiMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 布隆过滤器全量重建任务(W3)。
 *
 * 为什么需要重建:新建 POI 的增量 add 能覆盖新 id,但「初始化导入」和
 * 「布隆误删/损坏」都要求有一条全量兜底路径。
 *
 * 重建策略:分页扫 poi_id 主键(千万级也不拉爆内存)写入 staging 位图,
 * 完成后 RENAME 原子替换活跃 key——读方永远看到一份完整位图,不存在半新半旧。
 * 代价:重建期间写入的是 staging,活跃 key 少了增量 id(由下一次重建收敛),
 * 误判方向仍是「可能存在」,不丢数据。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "citywalk.poi.bloom-enabled", havingValue = "true", matchIfMissing = true)
public class BloomWarmupTask {

    private static final int PAGE = 5000;

    private final PoiMapper poiMapper;
    private final RedisBloomFilter bloom;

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
}
