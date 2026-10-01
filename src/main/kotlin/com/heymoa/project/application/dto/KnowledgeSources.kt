package com.heymoa.project.application.dto

/**
 * 지식 항목·관계가 나온 회의와 그 제목. 외부 에이전트 도구가 결과마다 「어느 회의에서」를 붙일 때 읽는다.
 *
 * 노드는 확정한 회의 하나, 할 일은 편입된 검토 항목들의 회의(사람이 만든 할 일은 없음), 관계는 확정한 회의 하나다.
 *
 * [memberRevisedTaskIds] 는 **지금 판을 멤버가 화면에서 쓴** 할 일이다 — 회의에서 승격된 뒤 멤버가 고쳤거나 처음부터
 * 멤버가 만든 것. 회의를 출처로 붙여도 지금 내용은 그 회의가 승인한 것이 아니다.
 */
data class KnowledgeSources(
    val itemMeetings: Map<String, List<String>>,
    val relationMeetings: Map<String, String>,
    val meetingTitles: Map<String, String>,
    val memberRevisedTaskIds: Set<String>,
)
