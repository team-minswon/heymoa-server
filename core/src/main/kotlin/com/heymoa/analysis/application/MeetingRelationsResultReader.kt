package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingItemEnrichmentResult
import com.heymoa.analysis.application.dto.MeetingRelationsResult

/** 보관한 분석 콜백 원문에서 성공한 RELATIONS 결과를 읽습니다. 그 영역이 성공하지 않았으면 null 입니다. */
interface MeetingRelationsResultReader {
    fun relations(callbackBody: String): MeetingRelationsResult?

    /** RELATIONS 영역이 성공이나 실패로 정해졌는가. 누적 callback 이 아직 그 영역을 내지 않았으면 false 입니다. */
    fun relationsDecided(callbackBody: String): Boolean

    /** 성공한 ITEM_ENRICHMENT 결과. 그 영역이 성공하지 않았으면 null 입니다. */
    fun enrichment(callbackBody: String): MeetingItemEnrichmentResult?
}
