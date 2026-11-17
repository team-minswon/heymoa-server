package com.heymoa.support

/** `@TestPropertySource(properties = [...])` 에 이 상수들을 같은 순서로 전부 넘겨야 검사들이 컨텍스트 한 벌을 나눕니다. */
object SharedAlternateContext {
    const val NO_PUBLISH_KICK = "transcript-analysis.publish.kick=false"
}
