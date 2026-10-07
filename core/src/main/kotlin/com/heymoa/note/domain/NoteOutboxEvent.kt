package com.heymoa.note.domain

/** note 가 아웃박스로 내보내는 이벤트. */
enum class NoteOutboxEvent {
    /** 큐로 안 나간다. 디스패처가 직접 S3 `notes/{noteId}/` 를 비운다. */
    NOTE_AUDIO_PURGE,

    /** ai 가 그 노트의 행을 지운다. */
    NOTE_DELETED,
}
