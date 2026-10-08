package com.heymoa.analysis.application

import com.heymoa.proposal.application.dto.AnalysisCandidateLedger
import com.heymoa.proposal.application.dto.AnalysisCandidateLedgerEntry
import org.springframework.stereotype.Component
import tools.jackson.databind.MapperFeature
import tools.jackson.databind.SerializationFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.kotlinModule
import java.security.MessageDigest
import java.text.Normalizer

@Component
class AnalysisCandidateLedgerSnapshotFactory(
    private val objectMapper: JsonMapper = JsonMapper.builder()
        .addModule(kotlinModule())
        .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
        // Jackson 3 는 `SORT_CREATOR_PROPERTIES_FIRST` 가 기본 켜짐이고, Kotlin data class 는
        // **모든 속성이 생성자 속성**이라 그쪽이 위 정렬을 통째로 이긴다. 끄지 않으면
        // 알파벳 정렬을 켜 둔 채로 선언 순서가 나가고, 해시가 조용히 달라진다.
        .disable(MapperFeature.SORT_CREATOR_PROPERTIES_FIRST)
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
        .build(),
) {
    operator fun invoke(noteId: String, candidates: List<AnalysisCandidateLedgerEntry>): AnalysisCandidateLedger {
        val material = mapOf("noteId" to noteId, "candidates" to candidates)
        val normalized = Normalizer.normalize(objectMapper.writeValueAsString(material), Normalizer.Form.NFC)
        val snapshotKey = MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return AnalysisCandidateLedger(snapshotKey, candidates)
    }
}
