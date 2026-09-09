package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo
import com.heymoa.analysis.application.dto.PersistAnalysisResultCommand
import com.heymoa.analysis.domain.MeetingItemKind
import com.heymoa.common.domain.InvalidTsidException
import io.hypersistence.tsid.TSID
import jakarta.validation.Valid
import jakarta.validation.constraints.Min

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "status")
@JsonSubTypes(
    JsonSubTypes.Type(value = AnalysisSucceededCallback::class, name = "SUCCEEDED"),
    JsonSubTypes.Type(value = AnalysisFailedCallback::class, name = "FAILED"),
)
sealed interface AnalysisCallbackRequest {
    fun toCommand(): PersistAnalysisResultCommand
}

/**
 * 섹션이 발신 단위다 — 섹션별 부분 발신(APP-198)이 오면 이 배열의 원소 하나씩 보내면 된다.
 * 본문의 `analysisId`는 읽지 않는다. 잡을 특정하는 것은 경로 변수다.
 */
data class AnalysisSucceededCallback(@field:Valid val sections: List<AnalysisSectionPayload>) :
    AnalysisCallbackRequest {
    override fun toCommand() = PersistAnalysisResultCommand.Succeeded(
        sections.map { section ->
            PersistAnalysisResultCommand.Section(
                section.kind,
                section.items.map { item ->
                    PersistAnalysisResultCommand.Item(
                        item.content,
                        item.evidence,
                        item.sourceCandidates.map {
                            PersistAnalysisResultCommand.Candidate(it.candidateId, it.revision)
                        },
                    )
                },
            )
        },
    )
}

data class AnalysisSectionPayload(val kind: MeetingItemKind, @field:Valid val items: List<MeetingItemPayload>)

/** `evidence`는 비어 있어도 된다. 서버가 앞 3개만 저장하고 이 노트 소속이 아닌 id는 버린다. */
data class MeetingItemPayload(
    val content: String,
    val evidence: List<String> = emptyList(),
    @field:Valid val sourceCandidates: List<CandidateRevisionReferencePayload> = emptyList(),
)

data class CandidateRevisionReferencePayload(val candidateId: String, @field:Min(1) val revision: Long) {
    init {
        if (!TSID.isValid(candidateId)) throw InvalidTsidException()
    }
}

data class AnalysisFailedCallback(val error: AnalysisErrorPayload) : AnalysisCallbackRequest {
    override fun toCommand() = PersistAnalysisResultCommand.Failed(error.code, error.message)
}

data class AnalysisErrorPayload(val code: String, val message: String)
