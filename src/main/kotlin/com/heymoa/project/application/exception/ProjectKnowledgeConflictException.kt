package com.heymoa.project.application.exception

import com.heymoa.shared.domain.BaseException

class ProjectKnowledgeConflictException(reasons: List<Enum<*>> = emptyList()) :
    BaseException(reasons.joinToString(",") { it.name }.ifEmpty { null })
