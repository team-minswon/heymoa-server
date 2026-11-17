package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisInputScope

interface MeetingAnalysisRequestReadPort {
    fun read(body: String): MeetingAnalysisInputScope
}
