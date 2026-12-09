-- CityWalk V1 初始化 schema(docs/04 简化版)
-- 约定:坐标存 WGS84(lng 在前);金额单位分;时间 DATETIME(3)

CREATE TABLE `user`
(
    uid        BIGINT       NOT NULL PRIMARY KEY COMMENT '雪花 ID',
    phone_hash CHAR(64)     NOT NULL COMMENT 'SHA-256(手机号),唯一索引用于查重',
    nickname   VARCHAR(64)  NULL,
    city_code  CHAR(6)      NULL,
    status     TINYINT      NOT NULL DEFAULT 1 COMMENT '1 正常 2 冻结 3 注销',
    created_at DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_phone_hash (phone_hash)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '用户';

CREATE TABLE poi
(
    poi_id     BIGINT        NOT NULL PRIMARY KEY AUTO_INCREMENT,
    name       VARCHAR(128)  NOT NULL,
    category   VARCHAR(32)   NOT NULL COMMENT '咖啡/餐饮/景点/公园/书店/酒吧/购物/亲子',
    city_code  CHAR(6)       NOT NULL,
    lng        DECIMAL(10, 6) NOT NULL COMMENT 'WGS84 经度',
    lat        DECIMAL(9, 6)  NOT NULL COMMENT 'WGS84 纬度',
    rating     DECIMAL(2, 1)  NOT NULL DEFAULT 4.0,
    price_avg  INT           NULL COMMENT '人均(元)',
    status     TINYINT       NOT NULL DEFAULT 1 COMMENT '1 营业 2 暂停 3 关闭',
    created_at DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    KEY idx_city_category (city_code, category),
    KEY idx_lng_lat (lng, lat)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT 'POI 主数据';

CREATE TABLE content
(
    content_id   BIGINT       NOT NULL PRIMARY KEY,
    author_id    BIGINT       NOT NULL,
    type         TINYINT      NOT NULL DEFAULT 1 COMMENT '1 笔记 2 评价 3 路线攻略',
    title        VARCHAR(128) NULL,
    body         TEXT         NULL,
    poi_ids      JSON         NULL COMMENT '关联 POI,如 [123,456];检索走 ES,不建 MySQL JSON 索引',
    lng          DOUBLE       NULL COMMENT '冗余坐标,供附近内容召回',
    lat          DOUBLE       NULL,
    audit_status TINYINT      NOT NULL DEFAULT 1 COMMENT '0 草稿 1 待审 2 审核中 3 上线 4 驳回 5 下线',
    created_at   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    KEY idx_author_time (author_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '笔记/评价';

CREATE TABLE coupon_template
(
    template_id  BIGINT      NOT NULL PRIMARY KEY,
    poi_id       BIGINT      NOT NULL,
    title        VARCHAR(128) NULL,
    discount     INT         NULL COMMENT '面额(分)',
    threshold    INT         NULL COMMENT '门槛(分)',
    total_stock  INT         NOT NULL,
    issued_stock INT         NOT NULL DEFAULT 0,
    per_user     INT         NOT NULL DEFAULT 1,
    begin_at     DATETIME(3) NULL,
    end_at       DATETIME(3) NULL,
    status       TINYINT     NOT NULL DEFAULT 1 COMMENT '1 生效 2 停发',
    KEY idx_poi (poi_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '券模板';

CREATE TABLE coupon_instance
(
    coupon_id   BIGINT      NOT NULL PRIMARY KEY,
    order_id    BIGINT      NOT NULL,
    template_id BIGINT      NOT NULL,
    uid         BIGINT      NOT NULL,
    poi_id      BIGINT      NOT NULL,
    status      TINYINT     NOT NULL DEFAULT 1 COMMENT '1 已发放 2 已使用 3 已过期 4 已退款',
    verify_code CHAR(16)    NOT NULL,
    expire_at   DATETIME(3) NULL,
    verified_at DATETIME(3) NULL,
    UNIQUE KEY uk_verify_code (verify_code),
    KEY idx_uid_status (uid, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '券实例';

CREATE TABLE coupon_order
(
    order_id  BIGINT      NOT NULL PRIMARY KEY COMMENT 'uid 基因 + 雪花(docs/04 §3.1)',
    uid       BIGINT      NOT NULL,
    template_id BIGINT    NOT NULL,
    poi_id    BIGINT      NOT NULL,
    amount    INT         NOT NULL DEFAULT 0 COMMENT '券面额快照(分)',
    status    TINYINT     NOT NULL DEFAULT 1 COMMENT '1 已创建 2 已完成 3 已回滚',
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    KEY idx_uid_time (uid, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '领券订单';

CREATE TABLE outbox
(
    event_id     BIGINT      NOT NULL PRIMARY KEY,
    topic        VARCHAR(64) NOT NULL,
    event_key    VARCHAR(64) NOT NULL COMMENT '分区键:contentId / orderId 等',
    payload      JSON        NOT NULL,
    status       TINYINT     NOT NULL DEFAULT 0 COMMENT '0 待投递 1 已投递 2 死信',
    retry_count  INT         NOT NULL DEFAULT 0,
    created_at   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    published_at DATETIME(3) NULL,
    KEY idx_status_id (status, event_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT 'Outbox 事件表(ADR-0006,W4 接入投递器)';
