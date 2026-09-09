package com.heymoa.project.application.exception

import com.heymoa.project.domain.ProjectAnalysisRejectReason

/** validator 위반 메시지(사유 코드)를 enum 으로 옮깁니다. 코드가 아닌 메시지는 형식 오류로 봅니다. */
fun projectRejectReasons(codes: List<String>): List<ProjectAnalysisRejectReason> = codes.map { code ->
    ProjectAnalysisRejectReason.entries.firstOrNull { it.name == code } ?: ProjectAnalysisRejectReason.FORMAT_INVALID
}.distinct()
