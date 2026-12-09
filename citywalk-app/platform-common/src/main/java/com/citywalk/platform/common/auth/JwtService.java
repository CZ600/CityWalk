package com.citywalk.platform.common.auth;

import com.citywalk.platform.common.exception.BizException;
import com.citywalk.platform.common.exception.ErrorCode;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 标准 RFC 7519 HS256 JWT 工具。
 * 使用 JDK 原生 HMAC-SHA256 + Jackson 实现，零额外外部依赖，严格校验 alg=HS256 防 alg:none 攻击。
 */
@Component
public class JwtService {

    private static final String HMAC_ALG = "HmacSHA256";
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final byte[] secretBytes;
    private final long expireSeconds;
    private final ObjectMapper objectMapper;

    public JwtService(
            @Value("${citywalk.auth.jwt-secret:citywalk-dev-jwt-secret-please-change-in-prod-32bytes}") String secret,
            @Value("${citywalk.auth.expire-seconds:86400}") long expireSeconds,
            ObjectMapper objectMapper) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 16) {
            throw new IllegalArgumentException("citywalk.auth.jwt-secret length must be >= 16 bytes");
        }
        this.secretBytes = secret.getBytes(StandardCharsets.UTF_8);
        this.expireSeconds = expireSeconds;
        this.objectMapper = objectMapper;
    }

    public long getExpireSeconds() {
        return expireSeconds;
    }

    public String issueToken(long uid, UserRole role) {
        long nowSec = Instant.now().getEpochSecond();
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "HS256");
        header.put("typ", "JWT");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sub", String.valueOf(uid));
        payload.put("uid", uid);
        payload.put("role", role.name());
        payload.put("iat", nowSec);
        payload.put("exp", nowSec + expireSeconds);

        try {
            String headerB64 = URL_ENCODER.encodeToString(objectMapper.writeValueAsBytes(header));
            String payloadB64 = URL_ENCODER.encodeToString(objectMapper.writeValueAsBytes(payload));
            String signingInput = headerB64 + "." + payloadB64;
            String signatureB64 = URL_ENCODER.encodeToString(sign(signingInput));
            return signingInput + "." + signatureB64;
        } catch (Exception e) {
            throw new IllegalStateException("JWT issue failed", e);
        }
    }

    public AuthUser parseAndVerify(String token) {
        if (token == null || token.isBlank()) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "登录凭证无效或已过期");
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "登录凭证无效或已过期");
        }

        try {
            byte[] headerBytes = URL_DECODER.decode(parts[0]);
            Map<String, Object> header = objectMapper.readValue(headerBytes, MAP_TYPE);
            if (!"HS256".equals(header.get("alg"))) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "登录凭证无效或已过期");
            }

            String signingInput = parts[0] + "." + parts[1];
            byte[] expectedSig = sign(signingInput);
            byte[] actualSig = URL_DECODER.decode(parts[2]);
            if (!MessageDigest.isEqual(expectedSig, actualSig)) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "登录凭证无效或已过期");
            }

            byte[] payloadBytes = URL_DECODER.decode(parts[1]);
            Map<String, Object> payload = objectMapper.readValue(payloadBytes, MAP_TYPE);

            Object expObj = payload.get("exp");
            if (!(expObj instanceof Number expNum)) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "登录凭证无效或已过期");
            }
            long nowSec = Instant.now().getEpochSecond();
            if (expNum.longValue() <= nowSec) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "登录凭证无效或已过期");
            }

            Object uidObj = payload.get("uid");
            if (!(uidObj instanceof Number uidNum)) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "登录凭证无效或已过期");
            }
            long uid = uidNum.longValue();

            Object roleObj = payload.get("role");
            UserRole role = roleObj == null ? UserRole.USER : UserRole.valueOf(String.valueOf(roleObj));
            return new AuthUser(uid, role);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "登录凭证无效或已过期");
        }
    }

    private byte[] sign(String signingInput) throws GeneralSecurityException {
        Mac mac = Mac.getInstance(HMAC_ALG);
        mac.init(new SecretKeySpec(secretBytes, HMAC_ALG));
        return mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8));
    }
}
