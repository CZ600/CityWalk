package com.citywalk.user.service;

import com.citywalk.platform.common.auth.JwtService;
import com.citywalk.platform.common.auth.PasswordHasher;
import com.citywalk.platform.common.auth.UserRole;
import com.citywalk.platform.common.exception.BizException;
import com.citywalk.platform.common.exception.ErrorCode;
import com.citywalk.platform.common.util.HashUtil;
import com.citywalk.user.domain.UserEntity;
import com.citywalk.user.mapper.UserMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private UserMapper userMapper;

    private JwtService jwtService;
    private UserService userService;

    @BeforeEach
    void setUp() {
        jwtService = new JwtService("citywalk-unit-test-secret-key-32-bytes", 3600, new ObjectMapper());
        userService = new UserService(userMapper, jwtService);
    }

    @Test
    void register_hashesPasswordAndIssuesJwt() {
        when(userMapper.selectCount(any())).thenReturn(0L);
        doAnswer(inv -> {
            UserEntity entity = inv.getArgument(0);
            entity.setUid(10001L);
            return 1;
        }).when(userMapper).insert(any(UserEntity.class));

        UserService.AuthResult result = userService.register("13800138000", "pass1234", "漫步者", "310100", "MERCHANT");

        assertThat(result.token()).isNotBlank();
        assertThat(result.user().getUid()).isEqualTo(10001L);
        assertThat(result.user().getRole()).isEqualTo("MERCHANT");
        assertThat(PasswordHasher.matches("pass1234", result.user().getPasswordHash())).isTrue();
        assertThat(jwtService.parseAndVerify(result.token()).role()).isEqualTo(UserRole.MERCHANT);
    }

    @Test
    void register_duplicatePhoneThrowsBizException() {
        when(userMapper.selectCount(any())).thenReturn(1L);

        assertThatThrownBy(() -> userService.register("13800138000", "pass1234", "a", "310100", "USER"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("已注册");
    }

    @Test
    void login_successAndFailureScenarios() {
        UserEntity stored = new UserEntity();
        stored.setUid(20002L);
        stored.setPhoneHash(HashUtil.sha256Hex("13900139000"));
        stored.setPasswordHash(PasswordHasher.hash("right-pwd"));
        stored.setRole("ADMIN");
        stored.setStatus(1);

        when(userMapper.selectOne(any())).thenReturn(stored);

        UserService.AuthResult ok = userService.login("13900139000", "right-pwd");
        assertThat(jwtService.parseAndVerify(ok.token()).uid()).isEqualTo(20002L);
        assertThat(jwtService.parseAndVerify(ok.token()).role()).isEqualTo(UserRole.ADMIN);

        assertThatThrownBy(() -> userService.login("13900139000", "wrong-pwd"))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode()).isEqualTo(ErrorCode.UNAUTHORIZED));

        stored.setStatus(2);
        assertThatThrownBy(() -> userService.login("13900139000", "right-pwd"))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }
}
