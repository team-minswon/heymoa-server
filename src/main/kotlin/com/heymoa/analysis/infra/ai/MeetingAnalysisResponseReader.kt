package com.heymoa.analysis.infra.ai

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.analysis.domain.MeetingAnalysisReceipt
import org.springframework.stereotype.Component

@Component
class MeetingAnalysisResponseReader(mapper: ObjectMapper) {
    private val reader = mapper.meetingAnalysisReader(MeetingAnalysisReceipt::class.java)
    private val stored = mapper.copy().addMixIn(MeetingAnalysisReceipt::class.java, StoredFields::class.java)
        .addMixIn(com.heymoa.analysis.domain.MeetingRegionReceipt::class.java, StoredFields::class.java)
        .meetingAnalysisReader(MeetingAnalysisReceipt::class.java)

    fun read(body: String): MeetingAnalysisReceipt = parse(body, reader)
    fun readStored(body: String): MeetingAnalysisReceipt = parse(body, stored)

    private fun parse(body: String, reader: com.fasterxml.jackson.databind.ObjectReader): MeetingAnalysisReceipt = try {
        reader.readValue<MeetingAnalysisReceipt>(body)
    } catch (_: JsonProcessingException) {
        throw MeetingAnalysisResultInvalidException()
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private class StoredFields
}
