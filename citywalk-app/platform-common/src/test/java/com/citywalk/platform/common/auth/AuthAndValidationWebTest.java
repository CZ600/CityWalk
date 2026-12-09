package com.citywalk.platform.common.auth;

import com.citywalk.platform.common.api.ApiResponse;
import com.citywalk.platform.common.web.AuthInterceptor;
import com.citywalk.platform.common.web.GlobalExceptionHandler;
import com.citywalk.platform.common.web.JwtAuthFilter;
import com.citywalk.platform.common.web.TraceIdFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuthAndValidationWebTest {

    private JwtService jwtService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = new ObjectMapper();
        jwtService = new JwtService("citywalk-unit-test-secret-key-32-bytes", 3600, mapper);
        mockMvc = MockMvcBuilders.standaloneSetup(new SampleController())
                .addFilters(new TraceIdFilter(), new JwtAuthFilter(jwtService, mapper))
                .addInterceptors(new AuthInterceptor())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void cleanUp() {
        AuthContext.clear();
    }

    @Test
    void publicEndpoint_allowsAnonymous() throws Exception {
        mockMvc.perform(get("/v1/sample/public"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data").value("public"));
    }

    @Test
    void protectedEndpoint_rejectsMissingOrInvalidToken() throws Exception {
        mockMvc.perform(get("/v1/sample/user"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        mockMvc.perform(get("/v1/sample/user")
                        .header("Authorization", "Bearer invalid.token.here"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void adminEndpoint_rejectsUserRoleWith403() throws Exception {
        String userToken = jwtService.issueToken(2001L, UserRole.USER);

        mockMvc.perform(get("/v1/sample/admin")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void matchingRole_succeedsAndClearsAuthContext() throws Exception {
        String adminToken = jwtService.issueToken(9001L, UserRole.ADMIN);

        mockMvc.perform(get("/v1/sample/admin")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data").value(9001));

        assertThat(AuthContext.get()).isNull();
    }

    @Test
    void sseStream_supportsQueryToken() throws Exception {
        String userToken = jwtService.issueToken(3001L, UserRole.USER);

        mockMvc.perform(get("/v1/ai/chat/stream").param("token", userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(3001));
    }

    @Test
    void invalidPayload_triggers400BadParam() throws Exception {
        String userToken = jwtService.issueToken(4001L, UserRole.USER);

        mockMvc.perform(post("/v1/sample/validated")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"\",\"count\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_PARAM"));
    }

    @RestController
    static class SampleController {

        @GetMapping("/v1/sample/public")
        public ApiResponse<String> pub() {
            return ApiResponse.ok("public");
        }

        @RequireAuth
        @GetMapping("/v1/sample/user")
        public ApiResponse<Long> user() {
            return ApiResponse.ok(AuthContext.currentUid());
        }

        @RequireAuth(roles = {UserRole.ADMIN})
        @GetMapping("/v1/sample/admin")
        public ApiResponse<Long> admin() {
            return ApiResponse.ok(AuthContext.currentUid());
        }

        @RequireAuth
        @GetMapping("/v1/ai/chat/stream")
        public ApiResponse<Long> stream() {
            return ApiResponse.ok(AuthContext.currentUid());
        }

        @RequireAuth
        @PostMapping("/v1/sample/validated")
        public ApiResponse<String> validated(@Valid @RequestBody SampleReq req) {
            return ApiResponse.ok(req.title());
        }
    }

    record SampleReq(
            @NotBlank(message = "标题不能为空") String title,
            @Min(value = 1, message = "数量至少为 1") int count) {
    }
}
