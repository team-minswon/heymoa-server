package com.heymoa.project.application.exception

import com.heymoa.common.domain.BaseException
import com.heymoa.project.domain.ProjectAnalysisRejectReason

class ProjectAnalysisResultInvalidException(val reasons: List<ProjectAnalysisRejectReason>) :
    BaseException(reasons.joinToString(",") { it.name }) {
    constructor(reason: ProjectAnalysisRejectReason) : this(listOf(reason))
}
