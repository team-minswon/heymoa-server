package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingItemEnrichmentResult
import com.heymoa.analysis.application.dto.MeetingRelationsResult

/** 보관한 분석 콜백 원문에서 성공한 RELATIONS 결과를 읽습니다. 그 영역이 성공하지 않았으면 null 입니다. */
interface MeetingRelationsResultReader {
    fun relations(callbackBody: String): MeetingRelationsResult?

    /** 성공한 ITEM_ENRICHMENT 결과. 그 영역이 성공하지 않았으면 null 입니다. */
    fun enrichment(callbackBody: String): MeetingItemEnrichmentResult?
}
