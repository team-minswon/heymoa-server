package com.heymoa.transcription.application.exception

import com.heymoa.common.domain.BaseException

/**
 * 남의 녹음이 열려 있는데 그 기기의 연결이 끊겨 리스가 식었다. 워치독이 곧 닫는다.
 * [ActiveTranscriptionSessionException] 과 가르는 이유는 화면이 할 말이 달라서다 — 「녹음 중」이 아니라
 * 「녹음하던 기기와 연결이 끊겨 있어요, 잠시 뒤 다시」다.
 */
class RecorderDisconnectedException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
