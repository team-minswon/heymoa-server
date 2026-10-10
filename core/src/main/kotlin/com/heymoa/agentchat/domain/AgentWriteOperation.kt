package com.heymoa.agentchat.domain

/**
 * 에이전트 내부 쓰기 경로 하나가 하는 일. 쓰기 가드는 승인 행의 `tool` 이 경로의 작업과 짝인지 봅니다.
 *
 * **[toolName] 이 ai 도구 이름의 정본입니다.** server 가 정하고 ai(APP-929)가 이 이름을 따릅니다. 이름을
 * 바꾸면 그 사이 떠 있던 승인 카드가 짝 검사에서 전부 거절되므로, 바꿀 때는 ai 와 배포 순서를 맞춥니다.
 */
enum class AgentWriteOperation(val toolName: String) {
    NOTE_CREATE("heymoa_create_note"),
    NOTE_UPDATE("heymoa_update_note"),
    AGENDA_CREATE("heymoa_create_agenda"),
    AGENDA_UPDATE("heymoa_update_agenda"),
    AGENDA_DELETE("heymoa_delete_agenda"),
    NOTE_PARTICIPANTS_REPLACE("heymoa_replace_note_participants"),
    NOTE_GUEST_PARTICIPANT_CREATE("heymoa_create_note_guest_participant"),
    NOTE_GUEST_PARTICIPANTS_REPLACE("heymoa_replace_note_guest_participants"),
    REVIEW_ITEM_CREATE("heymoa_create_review_item"),
    REVIEW_ITEM_UPDATE("heymoa_update_review_item"),
    TASK_CREATE("heymoa_create_task"),
    TASK_UPDATE("heymoa_update_task"),
    SPEAKERS_ASSIGN("heymoa_assign_speakers"),
    SPEAKER_LABEL_ASSIGN("heymoa_assign_speaker_label"),
    SEGMENT_SPEAKER_ASSIGN("heymoa_assign_segment_speaker"),
    NOTIFICATION_READ("heymoa_mark_notification_read"),
    TASKS_BATCH_UPDATE("heymoa_batch_update_tasks"),
    TASKS_BATCH_CREATE("heymoa_batch_create_tasks"),
    REVIEW_ITEMS_BATCH_UPDATE("heymoa_batch_update_review_items"),
    NOTE_RESULT_MAIL_SEND("heymoa_send_note_result_mail"),
}
