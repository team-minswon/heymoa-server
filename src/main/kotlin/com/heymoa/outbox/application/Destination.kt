package com.heymoa.outbox.application

/**
 * 논리 큐 이름. 실제 큐 이름으로 바꾸는 것은 설정이다.
 *
 * 보내는 쪽과 받는 쪽이 같은 값을 써야 하는데 문자열이라 컴파일이 안 잡는다. 어긋나면
 * 예외도 로그도 없이 **아무도 안 읽는 큐로 간다.**
 */
object Destination {
    const val OUTBOUND = "outbound"
    const val MEDIA = "media"
    const val AI = "ai"
    const val ANALYSIS = "analysis"
    const val PROJECT_ANALYSIS = "project-analysis"
}
