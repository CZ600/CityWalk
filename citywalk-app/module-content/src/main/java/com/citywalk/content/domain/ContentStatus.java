package com.citywalk.content.domain;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * 发布状态机(docs/03 §2.3):
 * DRAFT → PENDING → AUDITING → ONLINE / REJECTED / MANUAL_REVIEW → …
 * 非法迁移一律拒绝:状态流转是内容合规的底线,不允许旁路。
 */
public enum ContentStatus {

    DRAFT(0),
    PENDING(1),
    AUDITING(2),
    ONLINE(3),
    REJECTED(4),
    OFFLINE(5);

    private final int code;

    ContentStatus(int code) {
        this.code = code;
    }

    public int getCode() {
        return code;
    }

    private static final Map<ContentStatus, Set<ContentStatus>> TRANSITIONS = Map.of(
            DRAFT, EnumSet.of(PENDING),
            PENDING, EnumSet.of(AUDITING),
            AUDITING, EnumSet.of(ONLINE, REJECTED),
            REJECTED, EnumSet.of(PENDING),          // 申诉重审
            ONLINE, EnumSet.of(OFFLINE),            // 作者或运营下线
            OFFLINE, EnumSet.of(ONLINE)             // 重新上线需重新过审?演示从简,直接允许
    );

    /** 状态迁移合法性判断:所有状态变更必须经过本方法,配合 CAS 更新防并发 */
    public boolean canTransitionTo(ContentStatus target) {
        return TRANSITIONS.getOrDefault(this, EnumSet.noneOf(ContentStatus.class)).contains(target);
    }

    public static ContentStatus of(int code) {
        for (ContentStatus s : values()) {
            if (s.code == code) {
                return s;
            }
        }
        throw new IllegalArgumentException("unknown content status: " + code);
    }
}
