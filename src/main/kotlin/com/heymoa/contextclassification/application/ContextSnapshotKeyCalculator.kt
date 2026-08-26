package com.heymoa.contextclassification.application

import com.fasterxml.jackson.databind.MapperFeature
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.databind.json.JsonMapper
import com.fasterxml.jackson.module.kotlin.kotlinModule
import com.heymoa.contextclassification.application.dto.ContextClassificationSnapshotMaterial
import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.text.Normalizer

@Component
class ContextSnapshotKeyCalculator(
    private val objectMapper: JsonMapper = JsonMapper.builder()
        .addModule(kotlinModule())
        .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
        .build(),
) {
    operator fun invoke(material: ContextClassificationSnapshotMaterial): String {
        // meetingEnded·boundarySequence·maxSequence 는 재료가 아니다. 회의 종료는 전사를 한 글자도
        // 바꾸지 않으므로(종료 뒤 sequence 는 늘어날 수 없다) 그때의 판정은 여전히 유효한데,
        // 재료에 넣으면 모든 회의의 마지막 배치가 읽기와 적용 사이에 확정적으로 stale 이 된다.
        // 응답에는 그대로 싣는다 — 소비자가 마감을 알아야 하기 때문이고, 정합성 판단에는 안 쓴다.
        val hashMaterial = linkedMapOf(
            "afterSequence" to material.afterSequence,
            "batch" to material.batch,
            "candidateHeads" to material.candidateHeads.sortedBy { it.candidateId },
            "contextWindow" to material.contextWindow,
            "noteId" to material.noteId,
            "schemaVersion" to material.schemaVersion,
            "toSequence" to material.toSequence,
        )
        val normalized = Normalizer.normalize(objectMapper.writeValueAsString(hashMaterial), Normalizer.Form.NFC)
        return MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
