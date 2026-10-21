package com.heymoa.transcription.application.exception

import com.heymoa.shared.domain.BaseException

/**
 * 중지된 채 기한이 지나 시스템이 자동 종료한 회의에 녹음 시작·재개를 요청했다(APP-1328). 사람이 끝낸 회의
 * (`MeetingAlreadyEndedException`)와 가른다 — 사용자가 직접 끝낸 적이 없어 「이미 종료」만으로는 왜 막히는지 모른다.
 */
class MeetingAutoEndedException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
