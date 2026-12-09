package com.citywalk.content.domain;

import com.citywalk.platform.common.exception.BizException;

/**
 * 状态机守卫:集中迁移规则,禁止业务代码散落 if-else 判断状态。
 * W2+ 核销状态机(CouponInstance)将复用同样的模式(CAS + 幂等键)。
 */
public final class ContentStateMachine {

    private ContentStateMachine() {
    }

    public static void transition(ContentEntity content, ContentStatus target) {
        ContentStatus current = ContentStatus.of(content.getAuditStatus());
        if (!current.canTransitionTo(target)) {
            throw new BizException("非法状态迁移: " + current + " → " + target);
        }
        content.setAuditStatus(target.getCode());
    }

    /** CAS 条件:UPDATE ... WHERE audit_status = 当前值,并发下只有一次生效 */
    public static String casCondition(ContentEntity content) {
        // 配合 Mapper 使用:WHERE content_id = ? AND audit_status = ?
        return "content_id = " + content.getContentId()
                + " AND audit_status = " + ContentStatus.of(content.getAuditStatus()).getCode();
    }
}
