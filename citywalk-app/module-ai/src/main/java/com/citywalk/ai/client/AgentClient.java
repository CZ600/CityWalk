package com.citywalk.ai.client;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.Map;

/**
 * agent-service(Python/AgentScope)的 HTTP 客户端。
 * 总超时在 Java 侧强制(20s,docs/05 §5.4),防止 Python 端失控拖垮调用方。
 */
@Slf4j
@Component
public class AgentClient {

    private static final ParameterizedTypeReference<ServerSentEvent<String>> SSE_TYPE =
            new ParameterizedTypeReference<>() {
            };

    private final WebClient webClient;
    private final Duration timeout;

    public AgentClient(@Value("${citywalk.ai.base-url:http://localhost:8000}") String baseUrl,
                       @Value("${citywalk.ai.token:dev-ai-token}") String token,
                       @Value("${citywalk.ai.timeout-ms:20000}") long timeoutMs) {
        this.timeout = Duration.ofMillis(timeoutMs);
        this.webClient = WebClient.builder()
                .baseUrl(baseUrl)
                .defaultHeader("X-Internal-Token", token)
                .build();
    }

    /** 同步调用:agent 不可用或超时时抛异常,由上层走降级链 */
    public String chat(String sessionId, String message) {
        Map<String, String> body = Map.of("session_id", sessionId, "message", message);
        String result = webClient.post()
                .uri("/v1/agent/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(String.class)
                .timeout(timeout)
                .block(timeout);
        log.debug("agent-service 返回: {}", result);
        return result;
    }

    /**
     * SSE 流式调用(W6):逐 token 转发 agent-service 的事件流。
     * timeout(Duration) 作用于「相邻事件的间隔」而非总时长——
     * 单个 token 间隔超限即判卡死,避免 hung 流吃掉整个预算;总预算由调用方 blockLast 控制。
     */
    public Flux<ServerSentEvent<String>> streamChat(String sessionId, String message) {
        Map<String, String> body = Map.of("session_id", sessionId, "message", message);
        return webClient.post()
                .uri("/v1/agent/chat/stream")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .bodyValue(body)
                .retrieve()
                .bodyToFlux(SSE_TYPE)
                .timeout(Duration.ofSeconds(10));
    }
}
