package com.citywalk.poi.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** POI 主数据(docs/04 §2.2 简化版)。坐标存 WGS84, lng 在前 */
@Data
@TableName("poi")
public class PoiEntity {

    @TableId(type = IdType.ASSIGN_ID)
    private Long poiId;

    private String name;

    /** 品类:咖啡/餐饮/景点/公园/书店/酒吧/购物/亲子 */
    private String category;

    private String cityCode;

    private BigDecimal lng;

    private BigDecimal lat;

    private BigDecimal rating;

    private Integer priceAvg;

    /** 1 营业 2 暂停 3 关闭 */
    private Integer status;

    private LocalDateTime createdAt;
}
