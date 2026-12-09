package com.citywalk.ai.client;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * 流式管道语义:事件名/数据透传、多行 data 压平、故障收敛为 fallback 事件。
 * (真实 SSE 编解码由 WebFlux 负责,这里只验证我们加的那一层。)
 */
@ExtendWith(MockitoExtension.class)
class AgentStreamProxyTest {

    @Mock
    private AgentClient agentClient;

    private AgentStreamProxy proxy;

    @BeforeEach
    void setUp() {
        proxy = new AgentStreamProxy(agentClient);
    }

    private static ServerSentEvent<String> sse(String event, String data) {
        return ServerSentEvent.<String>builder().event(event).data(data).build();
    }

    @Test
    @DisplayName("透传:token 事件按原顺序、原名、原样到达")
    void passthroughTokensInOrder() {
        when(agentClient.streamChat(anyString(), anyString())).thenReturn(Flux.just(
                sse("stage", "{\"stage\":\"started\"}"),
                sse("token", "{\"text\":\"武康\"}"),
                sse("token", "{\"text\":\"路\"}")));

        List<ServerSentEvent<String>> events =
                proxy.pipe("s1", "规划路线").collectList().block();

        assertThat(events).hasSize(3);
        assertThat(events.get(1).event()).isEqualTo("token");
        assertThat(events.get(1).data()).isEqualTo("{\"text\":\"武康\"}");
    }

    @Test
    @DisplayName("无事件名的 SSE 消息补默认名 message")
    void unnamedEventGetsMessageName() {
        when(agentClient.streamChat(anyString(), anyString()))
                .thenReturn(Flux.just(ServerSentEvent.<String>builder().data("x").build()));

        List<ServerSentEvent<String>> events =
                proxy.pipe("s1", "hi").collectList().block();

        assertThat(events.get(0).event()).isEqualTo("message");
    }

    @Test
    @DisplayName("多行 data 压成单行:SSE 的 data 字段不允许裸换行")
    void multilineDataFlattened() {
        when(agentClient.streamChat(anyString(), anyString()))
                .thenReturn(Flux.just(sse("token", "a\nb")));

        List<ServerSentEvent<String>> events =
                proxy.pipe("s1", "hi").collectList().block();

        assertThat(events.get(0).data()).isEqualTo("ab");
    }

    @Test
    @DisplayName("上游失败:整条流收敛为单个 fallback 事件,不向调用方抛错")
    void errorCollapsesToFallback() {
        when(agentClient.streamChat(anyString(), anyString()))
                .thenReturn(Flux.error(new RuntimeException("connection refused")));

        List<ServerSentEvent<String>> events =
                proxy.pipe("s1", "规划路线").collectList().block();

        assertThat(events).hasSize(1);
        assertThat(events.get(0).event()).isEqualTo("fallback");
        assertThat(events.get(0).data())
                .isNotBlank()
                .doesNotContain("\n");
    }

    @Test
    @DisplayName("部分 token 后断流:已发事件保留,末尾追加 fallback")
    void midStreamErrorStillYieldsFallbackTail() {
        when(agentClient.streamChat(anyString(), anyString())).thenReturn(Flux.concat(
                Flux.just(sse("token", "{\"text\":\"半\"}")),
                Flux.error(new RuntimeException("timeout"))));

        List<ServerSentEvent<String>> events =
                proxy.pipe("s1", "规划路线").collectList().block();

        assertThat(events).hasSize(2);
        assertThat(events.get(0).event()).isEqualTo("token");
        assertThat(events.get(1).event()).isEqualTo("fallback");
    }
}
