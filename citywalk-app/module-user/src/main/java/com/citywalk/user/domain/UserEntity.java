package com.citywalk.user.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户(docs/04 §2.1 简化版)。
 * 手机号只存哈希(唯一索引用于查重);passwordHash 通过 @JsonIgnore 禁止序列化返回。
 */
@Data
@TableName("`user`")
public class UserEntity {

    @TableId(type = IdType.ASSIGN_ID)
    private Long uid;

    /** SHA-256(手机号),唯一索引,用于查重与登录定位 */
    private String phoneHash;

    @JsonIgnore
    private String passwordHash;

    private String nickname;

    private String cityCode;

    /** USER / MERCHANT / ADMIN */
    private String role;

    /** 1 正常 2 冻结 3 注销 */
    private Integer status;

    private LocalDateTime createdAt;
}
