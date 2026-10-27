package com.heymoa.agentdelegation.presentation.mcp

import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.shared.domain.ProposalKind

/** 여러 도구 묶음이 같이 쓰는 어휘. 같은 뜻이 도구마다 다른 값으로 나가지 않게 한곳에 둔다. */
internal object McpVocabulary {
    /** 사람이 검토한 사실. 프로젝트 기억과 승인된 회의록 항목이 이 등급이다. */
    const val REVIEWED = "REVIEWED"

    /** AI 가 정리했고 사람이 확정하지 않은 글. 회의 요약·안건·회의 간 연결이 이 등급이다. 사실은 항목과 근거로 확인한다. */
    const val AI_PROPOSAL = "AI_PROPOSAL"

    /**
     * `source.revisionBy` 에서 회의 확정이 쓴 판. 나머지 값(`MEMBER`·`AGENT_CHAT`·`EXTERNAL_AGENT`)은 할 일 판 이력의 변경
     * 경로 이름 그대로다(APP-1461).
     */
    const val MEETING_APPROVAL = "MEETING_APPROVAL"

    /**
     * 항목 종류 선택지. 프로젝트 기억과 회의록 항목이 같은 선택지를 쓴다. `AGENDA` 는 뺐다 — 안건의 정본은 노트 안건(APP-925)이고
     * 프로젝트 기억에는 실측 0개였다(APP-1460). 안건은 `list_meeting_agendas` 로 읽는다.
     */
    val KIND = mapOf(
        "type" to "string",
        "enum" to ProposalKind.entries.filter { it != ProposalKind.AGENDA }.map { it.name },
        "description" to "이 종류만 냅니다. DECISION 결정, ACTION_ITEM 할 일, QUESTION 질문, ISSUE 쟁점 등. " +
            "안건은 list_meeting_agendas 로 읽습니다.",
    )

    /** 담당. 사람은 이름과 종류, 한 사람으로 풀리지 않은 회의 라벨은 라벨과 그 회의다. 이메일·사진은 싣지 않는다. */
    fun assignee(assignee: ResolvedAssignee?): Map<String, String>? = when (assignee) {
        null -> null
        is ResolvedAssignee.Person -> mapOf("name" to assignee.name, "type" to assignee.type.name)
        is ResolvedAssignee.SpeakerLabel -> mapOf("speakerLabel" to assignee.label, "meetingId" to assignee.noteId)
    }
}
