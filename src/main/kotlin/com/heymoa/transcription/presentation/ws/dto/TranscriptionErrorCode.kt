package com.heymoa.transcription.presentation.ws.dto

import com.heymoa.transcription.application.dto.TranscriptionStreamEvent

/**
 * 브라우저가 받는 오류 코드. 도메인의 [TranscriptionStreamEvent.Code] 와 **이름이 같아야 한다** —
 * `valueOf` 로 옮기므로 한쪽에만 값을 더하면 그 오류는 **전송 중에 죽고 아무것도 안 나간다.**
 * 실제로 그렇게 됐다: 값을 도메인에만 더하자 거절 프레임이 통째로 사라졌다.
 */
enum class TranscriptionErrorCode {
    INVALID_CLIENT_MESSAGE,
    INVALID_AUDIO_FRAME,
    STT_CONNECTION_FAILED,
    STT_TRANSCRIPTION_FAILED,
    INTERNAL_ERROR,

    /** 이 스트림의 주인이 아니다. **재시도해도 같다.** */
    NOT_SESSION_OWNER,

    /** 없는 세션·이미 닫힘·회의 종료·중복 연결. **재시도해도 같다.** */
    SESSION_NOT_CONNECTABLE,
    ;

    companion object {
        fun from(code: TranscriptionStreamEvent.Code): TranscriptionErrorCode = valueOf(code.name)
    }
}
