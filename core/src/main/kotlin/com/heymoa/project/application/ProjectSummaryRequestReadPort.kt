package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgeSnapshot

/** 보관한 프로젝트 요약 요청 본문에서 콜백 출처를 대조할 지식을 읽는다. 구현은 infra/ai 의 `ProjectSummaryRequestReader` 다. */
interface ProjectSummaryRequestReadPort {
    fun read(body: String): ProjectKnowledgeSnapshot
}
