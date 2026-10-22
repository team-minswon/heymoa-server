package com.heymoa.shared.application

import org.slf4j.MDC

/**
 * 로그 줄에 붙는 대상 식별자의 MDC 키다. OTel 자바 에이전트가 MDC 를 통째로 Loki 의 structured metadata 로 싣는다
 * (`OTEL_INSTRUMENTATION_LOGBACK_APPENDER_EXPERIMENTAL_CAPTURE_MDC_ATTRIBUTES=*`). 그래서 메시지에 `noteId=` 를 안 적은
 * 줄(외부 호출·예외 응답·SQL 실패)도 `| noteId="…"` 하나로 그 노트의 타임라인에 들어온다.
 *
 * 값은 TSID 만 싣는다. 이메일·이름·제목은 싣지 않는다(rule `logging`).
 */
object LogContext {
    const val USER_ID = "userId"
    const val NOTE_ID = "noteId"
    const val WORKSPACE_ID = "workspaceId"
}

/**
 * [entries] 를 MDC 에 싣고 [block] 을 돌린 뒤 **들어오기 전 값으로 되돌린다.** 지우기만 하면 요청 안에서 부른 경우
 * 바깥이 실어 둔 같은 키가 사라진다. 값이 null 인 키는 건드리지 않는다.
 *
 * 스레드가 재사용되는 자리(스케줄러·큐 리스너·풀)에서 안 되돌리면 다음 작업의 줄에 남의 노트가 붙는다.
 */
fun <T> withLogContext(vararg entries: Pair<String, String?>, block: () -> T): T {
    val present = entries.filter { it.second != null }
    val previous = present.map { (key, _) -> key to MDC.get(key) }
    present.forEach { (key, value) -> MDC.put(key, value) }
    try {
        return block()
    } finally {
        previous.forEach { (key, value) -> if (value == null) MDC.remove(key) else MDC.put(key, value) }
    }
}
