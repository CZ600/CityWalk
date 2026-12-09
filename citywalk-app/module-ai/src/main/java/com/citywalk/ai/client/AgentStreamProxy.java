package com.citywalk.ai.client;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

/**
 * SSE 管道(W6):agent-service 事件流 → 可直接写进 SseEmitter 的事件流。
 *
 * 职责两件事:
 *   1. 透传:事件名 + data 原样转发(客户端拿到的是 agent 的 token 序列);
 *   2. 降级:任何一步失败(连接拒绝/间隔超时/流中断)收敛成一个 fallback 事件,
 *      不让 AI 链路故障变成用户面前的白屏——与同步路径同一套降级哲学(ADR-0009)。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AgentStreamProxy {

    private final AgentClient agentClient;

    public Flux<ServerSentEvent<String>> pipe(String sessionId, String message) {
        return agentClient.streamChat(sessionId, message)
                .map(AgentStreamProxy::normalize)
                .onErrorResume(e -> {
                    log.warn("agent 流式调用失败,发送模板降级: {}", e.getMessage());
                    return Flux.just(fallback());
                });
    }

    /** 兜底事件:data 压成单行(SSE 的 data 不允许裸换行) */
    public static ServerSentEvent<String> fallback() {
        return ServerSentEvent.<String>builder()
                .event("fallback")
                .data(FallbackTemplates.itinerary().replace("\n", ""))
                .build();
    }

    private static ServerSentEvent<String> normalize(ServerSentEvent<String> event) {
        String data = event.data();
        if (data != null && data.indexOf('\n') >= 0) {
            // Python 端 json.dumps 默认无换行,防御性处理意外多行 data
            data = data.replace("\n", "");
        }
        return ServerSentEvent.<String>builder()
                .event(event.event() == null ? "message" : event.event())
                .data(data == null ? "" : data)
                .build();
    }
}
