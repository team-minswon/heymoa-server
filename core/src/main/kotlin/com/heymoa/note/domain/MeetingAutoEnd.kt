package com.heymoa.note.domain

/** 회의를 종료한 주체(노트 응답, PRO-67 I19). 지금은 자동 종료만 `SYSTEM` 으로 내고, 사람이 종료한 노트는 필드가 비어 예전과 같다. */
enum class MeetingEndedBy { USER, SYSTEM }

/** 시스템이 회의를 종료한 사유. 마지막 중지 후 정한 영업일이 지난 자동 종료 하나다. */
enum class MeetingEndReason { PAUSE_TIMEOUT, }
