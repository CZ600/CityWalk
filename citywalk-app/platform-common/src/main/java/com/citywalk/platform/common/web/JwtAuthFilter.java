package com.citywalk.platform.common.web;

import com.citywalk.platform.common.api.ApiResponse;
import com.citywalk.platform.common.auth.AuthContext;
import com.citywalk.platform.common.auth.AuthUser;
import com.citywalk.platform.common.auth.JwtService;
import com.citywalk.platform.common.exception.BizException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * JWT 认证过滤器：仅作用于 /v1/**。
 * 携带 Token 时负责验签并填充 AuthContext；未携带 Token 时放行，交由 AuthInterceptor 按 @RequireAuth 拦截。
 */
@Slf4j
@Component
@Order(3)
@RequiredArgsConstructor
public class JwtAuthFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final String STREAM_PATH = "/v1/ai/chat/stream";

    private final JwtService jwtService;
    private final ObjectMapper objectMapper;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String token = extractToken(request);
        if (token != null) {
            try {
                AuthUser user = jwtService.parseAndVerify(token);
                AuthContext.set(user);
            } catch (BizException e) {
                log.warn("JWT 校验失败 path={} reason={}", request.getRequestURI(), e.getMessage());
                writeUnauthorized(response, e.getMessage());
                return;
            }
        }
        try {
            chain.doFilter(request, response);
        } finally {
            AuthContext.clear();
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return uri == null || !uri.startsWith("/v1/");
    }

    private String extractToken(HttpServletRequest request) {
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith(BEARER_PREFIX)) {
            String candidate = authHeader.substring(BEARER_PREFIX.length()).trim();
            if (!candidate.isEmpty()) {
                return candidate;
            }
        }
        if ("GET".equalsIgnoreCase(request.getMethod()) && STREAM_PATH.equals(request.getRequestURI())) {
            String queryToken = request.getParameter("token");
            if (queryToken != null && !queryToken.isBlank()) {
                return queryToken.trim();
            }
        }
        return null;
    }

    private void writeUnauthorized(HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        ApiResponse<Void> body = ApiResponse.error("UNAUTHORIZED", message);
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}
