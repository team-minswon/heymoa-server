package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectConceptSummaryView

interface ProjectConceptSummaryQueryDao {
    fun find(projectId: String): ProjectConceptSummaryView?
}
