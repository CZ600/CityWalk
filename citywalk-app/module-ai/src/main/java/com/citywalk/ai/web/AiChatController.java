package com.citywalk.ai.web;

import com.citywalk.ai.client.AgentClient;
import com.citywalk.ai.client.AgentStreamProxy;
import com.citywalk.ai.client.FallbackTemplates;
import com.citywalk.platform.common.api.ApiResponse;
import com.citywalk.platform.common.auth.RequireAuth;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

/**
 * 智能助手入口(Java 侧薄网关,ADR-0009)。
 * 降级链:agent-service 超时/不可用 → 静态行程模板,业务不中断(docs/02 §4.3)。
 */
@Slf4j
@RestController
@RequestMapping("/v1/ai")
@RequiredArgsConstructor
public class AiChatController {

    private final AgentClient agentClient;
    private final AgentStreamProxy agentStreamProxy;

    @RequireAuth
    @PostMapping("/chat")
    public ApiResponse<Map<String, String>> chat(@Valid @RequestBody ChatRequest req) {
        try {
            String answer = agentClient.chat(req.sessionId(), req.message());
            return ApiResponse.ok(Map.of("source", "agent", "answer", answer));
        } catch (Exception e) {
            log.warn("agent-service 不可用,走模板降级: {}", e.getMessage());
            return ApiResponse.ok(Map.of("source", "fallback", "answer", FallbackTemplates.itinerary()));
        }
    }

    /**
     * SSE 流式入口(W6):透传 agent-service 的逐 token 事件;
     * 整条链路故障时收敛为单个 fallback 事件。虚拟线程承载长连接,
     * 阻塞写不占平台线程(Java 21 虚拟线程的典型用法)。
     */
    @RequireAuth
    @GetMapping(path = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestParam String message,
                             @RequestParam(defaultValue = "default") String sessionId) {
        SseEmitter emitter = new SseEmitter(30_000L);
        Thread.ofVirtual().name("ai-sse-").start(() -> {
            try {
                agentStreamProxy.pipe(sessionId, message)
                        .doOnNext(event -> send(emitter, event))
                        .blockLast(java.time.Duration.ofSeconds(30));
            } catch (Exception e) {
                log.warn("SSE 流式链路失败,发送降级模板: {}", e.getMessage());
                sendQuietly(emitter, AgentStreamProxy.fallback());
            } finally {
                emitter.complete();
            }
        });
        return emitter;
    }

    private void send(SseEmitter emitter, ServerSentEvent<String> event) {
        try {
            emitter.send(SseEmitter.event().name(event.event()).data(event.data()));
        } catch (Exception e) {
            // 客户端断开等写入失败:终止上游流,让 blockLast 抛错走清理
            throw new IllegalStateException("SSE 发送失败", e);
        }
    }

    private void sendQuietly(SseEmitter emitter, ServerSentEvent<String> event) {
        try {
            emitter.send(SseEmitter.event().name(event.event()).data(event.data()));
        } catch (Exception ignored) {
            // 连接已断开,降级事件无处可送
        }
    }

    public record ChatRequest(@NotBlank String message, String sessionId) {
    }
}
