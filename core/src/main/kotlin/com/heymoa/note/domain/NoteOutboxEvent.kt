package com.heymoa.note.domain

/** note 가 아웃박스로 내보내는 이벤트. */
enum class NoteOutboxEvent {
    /** 큐로 안 나간다. 디스패처가 직접 S3 `notes/{noteId}/` 를 비운다. */
    NOTE_AUDIO_PURGE,

    /** ai 가 그 노트의 행을 지운다. */
    NOTE_DELETED,

    /** 회의 밖 접두어에 저장한 옛 공유 PDF를 지웁니다. */
    NOTE_SHARE_PDF_PURGE,

    /** 에이전트가 요청한 회의 결과 메일. 큐 소비자가 id 로 메일을 다시 읽어 수신자마다 보냅니다. */
    NOTE_RESULT_MAIL_REQUESTED,

    /** 사용자가 회의록 PDF 를 첨부해 보내는 메일. 큐 소비자가 id 로 메일과 PDF 를 다시 읽어 수신자마다 보냅니다. */
    NOTE_SHARE_MAIL_REQUESTED,
}
