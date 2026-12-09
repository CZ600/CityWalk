package com.citywalk.platform.common.auth;

import com.citywalk.platform.common.exception.BizException;
import com.citywalk.platform.common.exception.ErrorCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    private static final String SECRET = "citywalk-unit-test-secret-key-32-bytes";
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void issueAndVerifyToken_success() {
        JwtService jwtService = new JwtService(SECRET, 3600, mapper);
        String token = jwtService.issueToken(10086L, UserRole.MERCHANT);

        AuthUser parsed = jwtService.parseAndVerify(token);
        assertThat(parsed.uid()).isEqualTo(10086L);
        assertThat(parsed.role()).isEqualTo(UserRole.MERCHANT);
    }

    @Test
    void expiredToken_rejected() {
        JwtService jwtService = new JwtService(SECRET, -10, mapper);
        String token = jwtService.issueToken(10086L, UserRole.USER);

        assertThatThrownBy(() -> jwtService.parseAndVerify(token))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode()).isEqualTo(ErrorCode.UNAUTHORIZED));
    }

    @Test
    void tamperedPayloadOrSignature_rejected() {
        JwtService jwtService = new JwtService(SECRET, 3600, mapper);
        String token = jwtService.issueToken(10086L, UserRole.USER);
        String[] parts = token.split("\\.");

        String forgedPayload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"uid\":1,\"role\":\"ADMIN\",\"exp\":9999999999}".getBytes(StandardCharsets.UTF_8));
        String forged = parts[0] + "." + forgedPayload + "." + parts[2];

        assertThatThrownBy(() -> jwtService.parseAndVerify(forged))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode()).isEqualTo(ErrorCode.UNAUTHORIZED));
    }

    @Test
    void algNoneAttack_rejected() {
        JwtService jwtService = new JwtService(SECRET, 3600, mapper);
        String header = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"uid\":1,\"role\":\"ADMIN\",\"exp\":9999999999}".getBytes(StandardCharsets.UTF_8));
        String unsigned = header + "." + payload + ".";

        assertThatThrownBy(() -> jwtService.parseAndVerify(unsigned))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode()).isEqualTo(ErrorCode.UNAUTHORIZED));
    }

    @Test
    void malformedToken_rejected() {
        JwtService jwtService = new JwtService(SECRET, 3600, mapper);

        assertThatThrownBy(() -> jwtService.parseAndVerify("not.a.valid.jwt"))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode()).isEqualTo(ErrorCode.UNAUTHORIZED));
        assertThatThrownBy(() -> jwtService.parseAndVerify("   "))
                .isInstanceOf(BizException.class);
    }
}
