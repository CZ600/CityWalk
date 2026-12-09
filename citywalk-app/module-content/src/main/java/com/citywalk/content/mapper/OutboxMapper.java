package com.citywalk.content.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.citywalk.content.domain.OutboxEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

public interface OutboxMapper extends BaseMapper<OutboxEntity> {

    /**
     * 批量锁定待投递事件(W4 核心查询)。
     *
     * FOR UPDATE SKIP LOCKED:多实例部署时,两个投递器扫同一批行,
     * 被别人锁住的行直接跳过而不是等待——天然分片,无重复投递、无相互阻塞。
     * MySQL 8.0+ 支持;面试高频点:为什么不用 SELECT ... FOR UPDATE(会串行化成单点)。
     */
    @Select("""
            SELECT * FROM outbox
            WHERE status = 0
            ORDER BY event_id
            LIMIT #{limit}
            FOR UPDATE SKIP LOCKED
            """)
    List<OutboxEntity> lockPending(@Param("limit") int limit);

    @Update("""
            UPDATE outbox
            SET status = 1, published_at = NOW(3)
            WHERE event_id = #{eventId}
            """)
    int markPublished(@Param("eventId") long eventId);

    /** 失败重试:计数 +1,超过上限转死信(人工介入),否则回到待投递 */
    @Update("""
            UPDATE outbox
            SET retry_count = retry_count + 1,
                status = IF(retry_count + 1 >= #{maxRetry}, 2, 0)
            WHERE event_id = #{eventId}
            """)
    int markFailed(@Param("eventId") long eventId, @Param("maxRetry") int maxRetry);
}
