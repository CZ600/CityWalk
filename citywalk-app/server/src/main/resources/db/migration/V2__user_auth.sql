-- CityWalk V2: 为用户表补齐加盐密码哈希与 RBAC 角色字段
ALTER TABLE `user`
    ADD COLUMN password_hash VARCHAR(128) NULL COMMENT 'PBKDF2WithHmacSHA256 密码哈希' AFTER phone_hash,
    ADD COLUMN role VARCHAR(16) NOT NULL DEFAULT 'USER' COMMENT 'USER / MERCHANT / ADMIN' AFTER city_code;
