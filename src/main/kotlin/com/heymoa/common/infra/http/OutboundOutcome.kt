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

/**
 * 나가는 호출 하나의 결말. [OutboundCallMetrics] 가 이 이름으로 셉니다.
 *
 * **한도를 4xx 에서 갈라내는 것이 이 enum 의 이유입니다.** 「우리가 틀린 것」과 「상대가 막은
 * 것」은 대응이 정반대인데 상태 코드만 보면 둘 다 4xx 입니다.
 *
 * 차단기는 이것을 안 씁니다 — 애노테이션이 예외 타입으로 판정하므로 판정기가 둘이 될 일이
 * 없습니다.
 */
enum class OutboundOutcome(val tag: String) {
    SUCCESS("success"),

    /** 4xx. **우리 요청이 틀린 것**이다 */
    CLIENT_ERROR("client_error"),

    /** 상대가 「지금은 그만」이라고 한 것 */
    THROTTLED("throttled"),
    SERVER_ERROR("server_error"),
    TIMEOUT("timeout"),
    CONNECT_FAILURE("connect_failure"),

    /** 위 어디에도 안 들어간 것. 이 칸이 늘면 분류를 다시 본다 */
    ERROR("error"),
    ;

    companion object {
        /**
         * **한도를 4xx 에서 갈라냅니다.** 둘은 대응이 정반대인데 상대마다 알리는 방식이 다릅니다 —
         * pyannote 는 429, GitHub 은 403 이나 429 에 `Retry-After` 를 싣습니다. 상태 코드 하나로는
         * 못 가르고 헤더를 같이 봅니다.
         *
         * Linear 는 한도 초과를 **400 의 본문**으로 알립니다. 본문은 여기서 못 읽습니다 — 읽으면
         * 호출부가 못 읽습니다. 그 상대의 한도는 호출부가 판단할 일입니다.
         */
        fun of(response: ClientHttpResponse): OutboundOutcome {
            val status = response.statusCode.value()
            return when {
                status < HttpStatus.BAD_REQUEST.value() -> SUCCESS

                status == HttpStatus.TOO_MANY_REQUESTS.value() -> THROTTLED

                // **5xx 보다 먼저 봅니다.** `503 + Retry-After` 는 상대가 고장 난 것이 아니라
                // 「지금 말고 그때 와라」입니다. 뒤에 두면 그 조합이 전부 server_error 로 새어,
                // 한도에 걸린 것과 상대가 망가진 것이 한 칸에 섞입니다
                response.headers.containsHeader(HttpHeaders.RETRY_AFTER) -> THROTTLED

                status >= HttpStatus.INTERNAL_SERVER_ERROR.value() -> SERVER_ERROR

                else -> CLIENT_ERROR
            }
        }

        /**
         * 원인 사슬을 훑습니다. 던져지는 것이 감싸인 예외일 수 있어서입니다.
         *
         * **연결을 먼저 봅니다** — [HttpConnectTimeoutException] 이 [HttpTimeoutException] 을
         * 상속하므로 순서를 뒤집으면 연결 타임아웃이 읽기 타임아웃으로 잡힙니다.
         *
         * 두 벌을 보는 이유는 나가는 호출이 요청 factory 를 두 종류 쓰기 때문입니다. JDK 쪽은
         * `java.net.http` 예외를, `SimpleClientHttpRequestFactory` 쪽은 [SocketTimeoutException]
         * 을 냅니다.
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
