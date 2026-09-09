package com.heymoa.analysis.application.exception

import com.heymoa.analysis.domain.MeetingAnalysisRejectReason

/** validator 위반 메시지(사유 코드)를 enum 으로 옮깁니다. 코드가 아닌 메시지는 형식 오류로 봅니다. */
fun rejectReasons(codes: List<String>): List<MeetingAnalysisRejectReason> = codes.map { code ->
    MeetingAnalysisRejectReason.entries.firstOrNull { it.name == code } ?: MeetingAnalysisRejectReason.FORMAT_INVALID
}.distinct()
