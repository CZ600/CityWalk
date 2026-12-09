package com.citywalk.content.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * Outbox 事件(ADR-0006):业务写库与事件写入同一事务,投递器异步搬运到 Kafka,
 * 解决「事务提交了但 MQ 消息丢了」的双写不一致。
 *
 * 目前挂在 content 模块(唯一使用方);第二个模块需要时再下沉 platform-common——
 * 避免过早抽象(docs/07 §3.1)。
 */
@Data
@TableName("outbox")
public class OutboxEntity {

    public static final int STATUS_PENDING = 0;
    public static final int STATUS_PUBLISHED = 1;
    public static final int STATUS_DEAD = 2;

    @TableId(type = IdType.ASSIGN_ID)
    private Long eventId;

    private String topic;

    /** 分区键:contentId / orderId 等,保证同实体事件有序 */
    private String eventKey;

    /** JSON 字符串 */
    private String payload;

    /** 0 待投递 1 已投递 2 死信 */
    private Integer status;

    private Integer retryCount;

    private LocalDateTime createdAt;

    private LocalDateTime publishedAt;
}
