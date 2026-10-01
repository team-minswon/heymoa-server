package com.heymoa.project.application.dto

/**
 * 지식 항목·관계가 나온 회의와 그 제목. 외부 에이전트 도구가 결과마다 「어느 회의에서」를 붙일 때 읽는다.
 *
 * 노드는 확정한 회의 하나, 할 일은 편입된 검토 항목들의 회의(사람이 만든 할 일은 없음), 관계는 확정한 회의 하나다.
 */
data class KnowledgeSources(
    val itemMeetings: Map<String, List<String>>,
    val relationMeetings: Map<String, String>,
    val meetingTitles: Map<String, String>,
)
