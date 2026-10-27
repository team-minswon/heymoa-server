package com.heymoa.support.docs

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tools.jackson.databind.JsonNode
import java.nio.file.Files
import java.nio.file.Path

class OpenApi3NormalizerCandidateLedgerTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `스냅샷 구조를 정규화해도 문서에서 만든 선택 언어 필드를 보존합니다`() {
        val source = tempDir.resolve("openapi3.yaml")
        val snippets = tempDir.resolve("snippets")
        val target = tempDir.resolve("openapi3.yml")
        Files.createDirectories(snippets)
        Files.writeString(
            source,
            """
            openapi: 3.0.1
            info: {title: API, version: 0}
            paths: {}
            components:
              schemas:
                TranscriptAnalysisSnapshotResponse:
                  type: object
                  properties:
                    data:
                      type: object
                      properties:
                        language: {type: string, enum: [ko, en], nullable: false}
            """.trimIndent(),
        )

        OpenApi3Normalizer.normalize(source, snippets, target)

        val data = openApiYamlMapper.readTree(target.toFile())
            .at("/components/schemas/TranscriptAnalysisSnapshotResponse/properties/data")
        assertThat(data.at("/properties/language/enum").values().map(JsonNode::asString))
            .containsExactly("ko", "en")
        assertThat(data.at("/properties/language/nullable").booleanValue()).isFalse()
        assertThat(data.path("required").values().map(JsonNode::asString)).doesNotContain("language")
    }

    @Test
    fun `analysis 후보 원장과 출처 pair를 공유 schema로 고정한다`() {
        val source = tempDir.resolve("openapi3.yaml")
        val snippets = tempDir.resolve("snippets")
        val target = tempDir.resolve("openapi3.yml")
        Files.createDirectories(snippets)
        Files.writeString(
            source,
            """
            openapi: 3.0.1
            info: {title: API, version: 0}
            paths: {}
            components:
              schemas:
                InternalNoteContextResponse:
                  type: object
                  properties:
                    data:
                      type: object
                      required: [candidateLedger]
                      properties: {candidateLedger: {type: object}}
            """.trimIndent(),
        )

        OpenApi3Normalizer.normalize(source, snippets, target)

        val schemas = openApiYamlMapper.readTree(target.toFile()).at("/components/schemas")
        val ledgerEntry = schemas.path("AnalysisCandidateLedgerEntry")
        assertThat(ledgerEntry.path("required").values().map { it.asString() }).containsExactly(
            "candidateId",
            "revision",
            "kind",
            "status",
            "closeReason",
            "content",
            "evidenceLinks",
            "createdSequence",
            "lastEvidenceSequence",
            "aiSemanticRevisionCount",
        )
        assertThat(ledgerEntry.path("oneOf")).hasSize(3)
        assertThat(ledgerEntry.at("/oneOf/0/properties/status/enum").values().map(JsonNode::asString))
            .containsExactly("OPEN")
        assertThat(ledgerEntry.at("/oneOf/0/properties/closeReason/enum").values().map { it.isNull })
            .containsExactly(true)
        assertThat(ledgerEntry.at("/oneOf/1/properties/status/enum").values().map(JsonNode::asString))
            .containsExactly("CLOSED")
        assertThat(ledgerEntry.at("/oneOf/1/properties/closeReason/enum").values().map(JsonNode::asString))
            .containsExactly("RETRACTED")
        assertThat(ledgerEntry.at("/oneOf/2/properties/kind/enum").values().map(JsonNode::asString))
            .containsExactly("QUESTION")
        assertThat(ledgerEntry.at("/oneOf/2/properties/status/enum").values().map(JsonNode::asString))
            .containsExactly("CLOSED")
        assertThat(ledgerEntry.at("/oneOf/2/properties/closeReason/enum").values().map(JsonNode::asString))
            .containsExactly("RESOLVED")
        assertThat(ledgerEntry.at("/properties/evidenceLinks").isObject).isTrue()
        assertThat(schemas.at("/AnalysisCandidateEvidenceLink/properties/role/enum").values().map { it.asString() })
            .containsExactly("SUPPORTS", "REFUTES", "CONDITIONS", "RETRACTS", "REFERENCES")
        // Jackson 3 의 NullNode.asString() 는 "null" 이 아니라 "" 다. 뜻(= enum 이 null 을 허용한다)을
        // 잃지 않게 노드 종류로 읽는다.
        assertThat(
            ledgerEntry.at("/properties/closeReason/enum").values()
                .map { if (it.isNull) "null" else it.asString() },
        ).containsExactly("RETRACTED", "RESOLVED", "null")
        assertThat(
            schemas.at("/InternalNoteContextResponse/properties/data/required").values().map { it.asString() },
        ).doesNotContain("candidateLedger")
        assertThat(
            schemas.at("/InternalNoteContextResponse/properties/data/properties/candidateLedger/${'$'}ref").asString(),
        ).isEqualTo("#/components/schemas/AnalysisCandidateLedger")
    }
}
