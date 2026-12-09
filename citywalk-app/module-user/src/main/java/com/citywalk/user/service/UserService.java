package com.citywalk.user.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.citywalk.platform.common.auth.JwtService;
import com.citywalk.platform.common.auth.PasswordHasher;
import com.citywalk.platform.common.auth.UserRole;
import com.citywalk.platform.common.exception.BizException;
import com.citywalk.platform.common.exception.ErrorCode;
import com.citywalk.platform.common.util.HashUtil;
import com.citywalk.user.domain.UserEntity;
import com.citywalk.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class UserService {

    private final UserMapper userMapper;
    private final JwtService jwtService;

    public AuthResult register(String phone, String password, String nickname, String cityCode, String roleStr) {
        String phoneHash = HashUtil.sha256Hex(phone);
        Long exists = userMapper.selectCount(new LambdaQueryWrapper<UserEntity>()
                .eq(UserEntity::getPhoneHash, phoneHash));
        if (exists != null && exists > 0) {
            throw new BizException("手机号已注册");
        }
        // 生产环境 MERCHANT/ADMIN 需后台审批，演示环境允许注册时指定以验证 RBAC 权限控制
        UserRole role = UserRole.fromString(roleStr);
        UserEntity user = new UserEntity();
        user.setPhoneHash(phoneHash);
        user.setPasswordHash(PasswordHasher.hash(password));
        user.setNickname(nickname);
        user.setCityCode(cityCode);
        user.setRole(role.name());
        user.setStatus(1);
        userMapper.insert(user);

        String token = jwtService.issueToken(user.getUid(), role);
        return new AuthResult(token, jwtService.getExpireSeconds(), user);
    }

    public AuthResult login(String phone, String password) {
        String phoneHash = HashUtil.sha256Hex(phone);
        UserEntity user = userMapper.selectOne(new LambdaQueryWrapper<UserEntity>()
                .eq(UserEntity::getPhoneHash, phoneHash));
        if (user == null || user.getPasswordHash() == null
                || !PasswordHasher.matches(password, user.getPasswordHash())) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "手机号或密码错误");
        }
        if (user.getStatus() == null || user.getStatus() != 1) {
            throw new BizException(ErrorCode.FORBIDDEN, "账号已冻结或注销");
        }
        UserRole role = UserRole.fromString(user.getRole());
        String token = jwtService.issueToken(user.getUid(), role);
        return new AuthResult(token, jwtService.getExpireSeconds(), user);
    }

    public UserEntity getByUid(long uid) {
        UserEntity user = userMapper.selectById(uid);
        if (user == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        return user;
    }

    public record AuthResult(String token, long expiresIn, UserEntity user) {
    }
}
