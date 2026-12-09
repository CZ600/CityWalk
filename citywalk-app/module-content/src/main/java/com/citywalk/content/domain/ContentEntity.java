package com.citywalk.content.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 笔记/评价(docs/04 §2.3 简化版)。poi_ids 存 JSON 数组字符串,检索走 ES(非 MySQL JSON 索引) */
@Data
@TableName("content")
public class ContentEntity {

    @TableId(type = IdType.ASSIGN_ID)
    private Long contentId;

    private Long authorId;

    /** 1 笔记 2 评价 3 路线攻略 */
    private Integer type;

    private String title;

    private String body;

    /** JSON 数组,如 [123,456] */
    private String poiIds;

    /** 冗余坐标,供附近内容召回 */
    private Double lng;
    private Double lat;

    /** 对应 ContentStatus.code */
    private Integer auditStatus;

    private LocalDateTime createdAt;
}
