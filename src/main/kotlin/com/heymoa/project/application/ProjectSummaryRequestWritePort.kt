package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgeSnapshot

/** 프로젝트 요약 요청 본문(ai 로 나가는 JSON)을 만든다. 구현은 infra/ai 의 `ProjectSummaryRequestWriter` 다. */
interface ProjectSummaryRequestWritePort {
    fun write(requestId: String, source: ProjectKnowledgeSnapshot): String
}
