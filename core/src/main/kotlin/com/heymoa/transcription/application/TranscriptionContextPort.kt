package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.TranscriptionContext

/**
 * 연결을 열 때 그 노트의 맥락을 만든다. 구현은 프로젝트 도메인이 가진다 — 프로젝트 이름·용어를 읽어야 하는데 transcription 은
 * 층 순서에서 project 보다 아래라 직접 import 할 수 없다(`BoundaryRuleTest`).
 *
 * **던져도 되지만 부르는 쪽이 삼킨다.** 맥락을 못 만들었다고 녹음이 시작되지 않아서는 안 된다.
 */
interface TranscriptionContextPort {
    fun contextOf(noteId: String): TranscriptionContext
}
