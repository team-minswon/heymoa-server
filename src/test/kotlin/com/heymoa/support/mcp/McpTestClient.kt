package com.heymoa.support.mcp

import org.springframework.core.env.Environment
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

/**
 * 외부 에이전트처럼 `/mcp` 에 JSON-RPC 를 보낸다. SDK 전송이 DispatcherServlet 밖의 서블릿이라 MockMvc 가 닿지
 * 않아 실제 포트로 부른다.
 *
 * 포트는 [Environment] 에서 **호출 시점에** 읽는다 — `local.server.port` 는 웹 서버가 뜬 뒤에 들어온다.
 */
@Component
class McpTestClient(private val mapper: JsonMapper, private val environment: Environment) {
    private val http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()

    fun post(
        method: String,
        params: Map<String, Any?> = emptyMap(),
        token: String?,
        origin: String? = null,
    ): McpResponse {
        val body = mapper.writeValueAsString(
            mapOf("jsonrpc" to "2.0", "id" to 1, "method" to method, "params" to params),
        )
        val request = HttpRequest.newBuilder(
            URI("http://localhost:${environment.getRequiredProperty("local.server.port")}/mcp"),
        )
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .apply { token?.let { header("Authorization", "Bearer $it") } }
            .apply { origin?.let { header("Origin", it) } }
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofString())
        return McpResponse(
            response.statusCode(),
            response.headers().firstValue("Retry-After").orElse(null),
            response.body(),
            response.headers().firstValue("WWW-Authenticate").orElse(null),
        )
    }

    fun initialize(token: String): McpResponse = post(
        "initialize",
        mapOf(
            "protocolVersion" to "2025-11-25",
            "capabilities" to emptyMap<String, Any>(),
            "clientInfo" to mapOf("name" to "heymoa-test", "version" to "1"),
        ),
        token,
    )

    fun callTool(token: String, name: String, arguments: Map<String, Any?> = emptyMap()): McpResponse =
        post("tools/call", mapOf("name" to name, "arguments" to arguments), token)

    fun json(response: McpResponse): JsonNode = mapper.readTree(response.body)
}

data class McpResponse(val status: Int, val retryAfter: String?, val body: String, val wwwAuthenticate: String? = null)
