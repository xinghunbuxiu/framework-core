package io.framework.api.gate;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.UUID;

/**
 * 后台执行器通过可信 SERVICE 凭据调用 EXTERNAL Gate action，始终重新鉴权与授权。
 */
public interface ServiceActionInvoker {
    /**
     * @throws RuntimeException 凭证缺失、鉴权失败、契约校验失败或 handler 失败时抛出
     */
    void invoke(String actionId, JsonNode input, UUID correlationId);
}
