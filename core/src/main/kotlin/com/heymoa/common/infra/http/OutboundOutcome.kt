package com.heymoa.common.infra.http

import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.client.ClientHttpResponse
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.http.HttpConnectTimeoutException
import java.net.http.HttpTimeoutException

enum class OutboundOutcome(val tag: String) {
    SUCCESS("success"),

    CLIENT_ERROR("client_error"),

    THROTTLED("throttled"),
    SERVER_ERROR("server_error"),
    TIMEOUT("timeout"),
    CONNECT_FAILURE("connect_failure"),

    ERROR("error"),
    ;

    companion object {
        /**
         * 한도는 상대마다 알리는 방식이 달라(pyannote 429, GitHub 403·429 + `Retry-After`) 헤더를 같이 봅니다. Linear 는 400 본문으로 알려 여기서는 못
         * 가립니다.
         */
        fun of(response: ClientHttpResponse): OutboundOutcome {
            val status = response.statusCode.value()
            return when {
                status < HttpStatus.BAD_REQUEST.value() -> SUCCESS

                status == HttpStatus.TOO_MANY_REQUESTS.value() -> THROTTLED

                // 5xx 보다 먼저 봅니다. `503 + Retry-After` 는 고장이 아니라 「그때 와라」입니다
                response.headers.containsHeader(HttpHeaders.RETRY_AFTER) -> THROTTLED

                status >= HttpStatus.INTERNAL_SERVER_ERROR.value() -> SERVER_ERROR

                else -> CLIENT_ERROR
            }
        }

        /**
         * 연결을 먼저 봅니다 — [HttpConnectTimeoutException] 이 [HttpTimeoutException] 을 상속합니다. JDK 쪽은 `java.net.http` 예외를,
         * `SimpleClientHttpRequestFactory` 쪽은 [SocketTimeoutException] 을 냅니다.
         */
        fun of(failure: Throwable): OutboundOutcome {
            generateSequence(failure) { if (it.cause === it) null else it.cause }.forEach {
                when (it) {
                    is HttpConnectTimeoutException,
                    is ConnectException,
                    is UnknownHostException,
                    is NoRouteToHostException,
                    -> return CONNECT_FAILURE

                    is HttpTimeoutException, is SocketTimeoutException -> return TIMEOUT
                }
            }
            return ERROR
        }
    }
}
