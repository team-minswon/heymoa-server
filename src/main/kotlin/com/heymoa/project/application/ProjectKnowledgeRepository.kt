package com.heymoa.project.application

import com.heymoa.analysis.domain.MeetingReviewItemRecord
import com.heymoa.project.domain.KnowledgeRelation
import com.heymoa.project.domain.ProjectTask
import com.heymoa.project.domain.ProjectTaskRevision

/** 프로젝트 지식 쓰기. 노드는 확정된 검토 항목이라 따로 저장하지 않고 찾아서 종료만 쓴다. */
interface ProjectKnowledgeRepository {
    /** 이 프로젝트에 편입된 지식 노드. 확정된 검토본의 포함 항목 중 할 일이 아닌 것이다. */
    fun findNode(projectId: String, itemId: String): MeetingReviewItemRecord?
    fun findTask(projectId: String, taskId: String): ProjectTask?
    fun findCurrentRelationsTouching(projectId: String, endpointId: String): List<KnowledgeRelation>

    /** 준 발화 중 이 프로젝트의 노트에 속한 것. */
    fun segmentsInProject(projectId: String, segmentIds: Collection<String>): Set<String>
    fun saveTask(task: ProjectTask): ProjectTask
    fun saveTaskRevision(revision: ProjectTaskRevision): ProjectTaskRevision
    fun saveRelation(relation: KnowledgeRelation): KnowledgeRelation
}
