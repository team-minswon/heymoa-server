package com.heymoa.support.docs

import java.time.Instant

object DocsFixtures {
    const val MEMBER_ID = "0HZX2K7M9Q4AC"
    const val OTHER_MEMBER_ID = "0HZX2K7M9Q4AM"
    const val WORKSPACE_ID = "0HZX2K7M9Q4AD"
    const val PROJECT_ID = "0HZX2K7M9Q4AE"
    const val NOTE_ID = "0HZX2K7M9Q4AF"
    const val OTHER_NOTE_ID = "0HZX2K7M9Q4AV"
    const val AGENDA_ID = "0HZX2K7M9Q4AW"
    const val OTHER_AGENDA_ID = "0HZX2K7M9Q4AX"
    const val CITATION_ID = "0HZX2K7M9Q4AZ"
    const val OTHER_PROPOSAL_ID = "0HZX2K7M9Q4B0"

    const val PARTICIPANT_ID = "0HZX2K7M9Q4AP"
    const val GUEST_PARTICIPANT_ID = "0HZX2K7M9Q4AQ"
    const val GUEST_ID = "0HZX2K7M9Q4AR"
    const val SESSION_ID = "0HZX2K7M9Q4AG"
    const val SEGMENT_ID = "0HZX2K7M9Q4AH"
    const val ANALYSIS_ID = "0K9GVJT2C4Q1Z"
    const val MEETING_ITEM_ID = "0HZX2K7M9Q4AN"

    const val KNOWLEDGE_RELATION_ID = "0K9GVJT2C4Q20"
    const val OTHER_KNOWLEDGE_ITEM_ID = "0K9GVJT2C4Q21"
    const val TERM_ID = "0K9GVJT2C4Q22"
    const val TERM = "HeyMoa"
    const val NOTIFICATION_ID = "0HZX2K7M9Q4AJ"
    const val INVITATION_ID = "0HZX2K7M9Q4AK"
    const val AGENT_TURN_ID = "0HZX2K7M9Q4AS"
    const val AGENT_APPROVAL_ID = "0HZX2K7M9Q4AT"
    const val MEMBER_NAME = "홍길동"
    const val MEMBER_EMAIL = "hong@example.com"
    const val GUEST_NAME = "박서준"
    const val WORKSPACE_NAME = "제품 팀"
    const val WORKSPACE_DESCRIPTION = "제품을 만드는 팀의 워크스페이스"
    const val PROJECT_NAME = "모바일 앱"
    const val PROJECT_DESCRIPTION = "Heymoa 모바일 앱 프로젝트"
    const val NOTE_TITLE = "주간 회의"
    const val REFRESH_TOKEN = "refresh-token-example"
    const val ACCESS_TOKEN = "access-token-example"
    const val INVITATION_TOKEN = "3q2wF0rQvXzYbA1cD2eF3gH4iJ5kL6mN7oP8rS9tUvw"
    const val TSID_PATTERN = "^[0-9A-HJKMNP-TV-Z]{13}$"

    val OCCURRED_AT: Instant = Instant.parse("2026-07-14T01:02:03Z")
    val INVITATION_EXPIRES_AT: Instant = Instant.parse("2026-07-15T01:02:03Z")
}
