package com.heymoa.project.application

import com.heymoa.project.domain.ProjectSummaryContent

interface ProjectSummaryStatementRepository {
    /** 요청이 받은 요약 진술을 소스·근거와 함께 넣는다. 한 번 넣으면 바뀌지 않는다. */
    fun saveAll(requestId: String, statements: List<ProjectSummaryContent.Statement>)
}
