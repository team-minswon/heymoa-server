package com.heymoa.analysis.application

import com.fasterxml.jackson.databind.JsonNode
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import org.springframework.stereotype.Component

/** 저장 입력의 식별자·참조·영역만 검증합니다. 관계 의미와 평가 판단은 AI가 소유합니다. */
@Component
class MeetingAnalysisResultValidator(private val previousResults: MeetingAnalysisPreviousResultHandler) {
    fun validate(request: JsonNode, result: JsonNode, terminal: Boolean) {
        val inputs = request.field("inputs")
        val requested = request.field("requestedRegions").list().map { it.text() }
        val previous = previousResults.callback(request)
        if (result.field("requestId") != request.field("requestId") ||
            result.field("noteId") != inputs.field("noteId") ||
            result.field("projectId") != inputs.field("projectId") ||
            result.field("requestedRegions") != request.field("requestedRegions") ||
            result.field("previousRunId") != request.field("previousRunId") ||
            result.field("retainedResults") != previousResults.retained(previous, requested) ||
            (previous != null && result.field("inputVersion") != previous.field("inputVersion"))
        ) {
            throw MeetingAnalysisRequestConflictException()
        }
        result.field("runId").tsid()
        result.field("inputVersion").text()
        val status = result.field("status").text()
        valid(if (terminal) status == "TERMINAL" else status in setOf("ACCEPTED", "RUNNING", "TERMINAL"))
        val regions = result.field("regions").list()
        valid(regions.map { it.field("region").text() } == requested)
        for (region in regions) {
            when (region.field("status").text()) {
                "FAILED" -> {
                    region.field("error").field("code").text()
                    region.field("error").field("message").text()
                    valid(region.path("result").isMissingNode && region.path("resultVersion").isNullOrMissing())
                }

                "SUCCEEDED" -> {
                    region.field("resultVersion").tsid()
                    valid(region.path("error").isNullOrMissing())
                    if (terminal) validateBody(inputs, region.field("region").text(), region.field("result"))
                }

                "PENDING" -> valid(!terminal && status != "TERMINAL")

                else -> throw MeetingAnalysisResultInvalidException()
            }
        }
    }

    private fun validateBody(inputs: JsonNode, region: String, body: JsonNode) {
        val review = inputs.path("reviewSnapshot")
        val references = if (review.isObject) {
            review.field("items").list().filter { it.field("included").booleanValue() }
                .map { it.field("reference") }.toSet()
        } else {
            inputs.field("proposals").list().map { it.field("reference") }.toSet()
        }
        val segments = inputs.field("utterances").list().map { it.field("id").text() }.toSet()
        fun reference(ref: JsonNode) = valid(ref in references)
        fun citations(value: JsonNode) {
            val ids = value.list().map { it.tsid() }
            valid(ids.distinct().size == ids.size && ids.all { it in segments })
        }
        if (region == "RELATIONS") {
            body.field("contexts").list().forEach {
                reference(it.field("proposal"))
                it.field("explanation").text()
                citations(it.field("citations"))
                judgment(it.field("judgment"))
            }
            body.field("relations").list().forEach {
                reference(it.field("source"))
                reference(it.field("target"))
                // 열린 kind와 생성 당시 이름·정의 버전을 그대로 저장합니다.
                valid(Regex("^[A-Z][A-Z0-9_]*$").matches(it.field("kind").text()))
                it.field("label").text()
                val version = it.field("definitionVersion")
                valid(version.isIntegralNumber && version.canConvertToLong() && version.longValue() > 0)
                it.field("reason").text()
                citations(it.field("citations"))
                judgment(it.field("judgment"))
            }
        } else {
            body.field("scope").text()
            body.field("criteria").text()
            val unavailable = body.field("unavailableReason")
            valid(unavailable.isNull || unavailable.isTextual)
            body.field("observations").list().forEach {
                it.field("axis").text()
                it.field("observation").text()
                it.field("suggestion").text()
                it.field("proposals").list().forEach(::reference)
                citations(it.field("citations"))
            }
        }
    }

    private fun judgment(value: JsonNode) {
        value.text()
    }

    private fun JsonNode.field(name: String): JsonNode = get(name) ?: throw MeetingAnalysisResultInvalidException()
    private fun JsonNode.list(): List<JsonNode> {
        valid(isArray)
        return toList()
    }
    private fun JsonNode.text(): String {
        valid(isTextual && textValue().isNotBlank())
        return textValue()
    }
    private fun JsonNode.tsid(): String = text().also { valid(Regex("^[0-9A-HJKMNP-TV-Z]{13}$").matches(it)) }
    private fun JsonNode.isNullOrMissing() = isNull || isMissingNode
    private fun valid(condition: Boolean) {
        if (!condition) throw MeetingAnalysisResultInvalidException()
    }
}
