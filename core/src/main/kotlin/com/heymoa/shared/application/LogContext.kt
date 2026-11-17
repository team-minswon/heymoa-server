package com.heymoa.shared.application

import org.slf4j.MDC

/** 로그 줄에 붙는 대상 식별자의 MDC 키입니다. OTel 자바 에이전트가 MDC 를 Loki structured metadata 로 싣습니다. 값은 TSID 만 싣습니다. */
object LogContext {
    const val USER_ID = "userId"
    const val NOTE_ID = "noteId"
    const val WORKSPACE_ID = "workspaceId"
}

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
