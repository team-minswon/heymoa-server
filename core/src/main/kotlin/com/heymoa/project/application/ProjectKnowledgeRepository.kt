package com.heymoa.project.application

import com.heymoa.analysis.domain.MeetingReviewItemRecord
import com.heymoa.project.domain.KnowledgeEndpoint
import com.heymoa.project.domain.KnowledgeRelation
import com.heymoa.project.domain.ProjectTask
import com.heymoa.project.domain.ProjectTaskRevision

/** 프로젝트 지식 쓰기. 노드는 확정된 검토 항목이라 따로 저장하지 않고 찾아서 종료만 쓴다. */
interface ProjectKnowledgeRepository {
    /** 이 프로젝트에 편입된 지식 노드. 확정된 검토본의 포함 항목 중 할 일이 아닌 것이다. */
    fun findNode(projectId: String, itemId: String): MeetingReviewItemRecord?

    /** [MeetingReviewItemRecord.end] 로 끝낸 노드를 저장한다. 모델은 변경 감지로 저장되지 않는다. */
    fun saveNode(node: MeetingReviewItemRecord)
    fun findTask(projectId: String, taskId: String): ProjectTask?
    fun saveTask(task: ProjectTask): ProjectTask
    fun saveTaskRevision(revision: ProjectTaskRevision): ProjectTaskRevision
    fun saveRelation(relation: KnowledgeRelation): KnowledgeRelation

    /** 그 확정이 회의 원장에서 저장한 관계 중 아직 닫히지 않은 것. 원장 관계는 이유가 없어 이유가 있는 관계는 빠진다. */
    fun findOpenLedgerRelations(
        approvalId: String,
        source: KnowledgeEndpoint,
        target: KnowledgeEndpoint,
        kind: String,
    ): List<KnowledgeRelation>

    /** 확정된 검토본의 포함 항목을 원장 명제 ID 로 찾는 끝점. 할 일은 승격된 할 일, 나머지는 검토 항목 자신이다. */
    fun approvedEndpoints(noteId: String): Map<String, KnowledgeEndpoint>
}
