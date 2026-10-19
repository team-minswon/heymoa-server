package com.heymoa.project.domain

import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import java.time.Instant

/**
 * 회의 확정 기록. 한 번 넣으면 바뀌지 않는다. JPA 를 모르는 도메인 모델이고 매핑은 영속 모듈의 `MeetingApprovalEntity` 가 한다.
 * id 는 요청 ID 로 부르는 쪽이 정한다. [createdAt] 은 저장 전 `Instant.EPOCH` 다(감사 기반 클래스가 그랬듯).
 */
class MeetingApproval private constructor(
    val id: String,
    val projectId: String,
    val noteId: String?,
    val approvedBy: String,
    val requestBody: String,
    val approvalVersion: Long,
    val createdAt: Instant,
) {
    fun requireSameRequest(requestId: String, projectId: String, noteId: String, approvedBy: String, body: String) {
        if (id != requestId || this.projectId != projectId || this.noteId != noteId ||
            this.approvedBy != approvedBy || requestBody != body
        ) {
            throw ProjectKnowledgeConflictException()
        }
    }

    companion object {
        fun create(
            id: String,
            projectId: String,
            noteId: String,
            approvedBy: String,
            requestBody: String,
            approvalVersion: Long,
        ) = MeetingApproval(id, projectId, noteId, approvedBy, requestBody, approvalVersion, Instant.EPOCH)

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(
            id: String,
            projectId: String,
            noteId: String?,
            approvedBy: String,
            requestBody: String,
            approvalVersion: Long,
            createdAt: Instant,
        ) = MeetingApproval(id, projectId, noteId, approvedBy, requestBody, approvalVersion, createdAt)
    }
}
