package io.framework.core.event;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.UUID;

/**
 * 事件投递对 EXTERNAL Gate action 的进程内唤起（ADR-0070）。
 */
public interface EventGateInvoker {
    /**
     * @throws RuntimeException 凭证缺失、鉴权失败、契约校验失败或 handler 失败时抛出
     */
    void invoke(String actionId, JsonNode input, UUID correlationId);
}
