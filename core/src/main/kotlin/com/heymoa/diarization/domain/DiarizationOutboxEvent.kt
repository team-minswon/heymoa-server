package com.heymoa.diarization.domain

/** 화자 분리가 아웃박스로 내보내는 이벤트. */
enum class DiarizationOutboxEvent {
    /**
     * 큐로 안 나간다. 디스패처가 직접 S3 의 그 회의 녹음(`notes/{noteId}/sessions/`·`notes/{noteId}/merged/`)만 비운다(APP-1374).
     * 노트 삭제의 `NOTE_AUDIO_PURGE` 와 달리 살아 있는 노트에 쓰므로 그 밖의 접두어는 건드리지 않는다.
     */
    NOTE_RECORDING_PURGE,
}
