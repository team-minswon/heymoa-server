package com.heymoa.support.docs.asyncapi

import com.heymoa.support.RepoLayout
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.transcription.domain.CaptureContract
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import tools.jackson.databind.ObjectMapper
import tools.jackson.dataformat.yaml.YAMLFactory

class AsyncApiMessageCoverageTest :
    DescribeSpec({
        val yamlMapper = ObjectMapper(YAMLFactory())
        val root = yamlMapper.readTree(RepoLayout.current.file("asyncapi.yml"))
        val restSchemas = yamlMapper.readTree(
            checkNotNull(AsyncApiMessageCoverageTest::class.java.getResourceAsStream("/openapi/proposal-schemas.yml"))
                .bufferedReader().use { it.readText() }
                .replace("__REF__", "${'$'}ref"),
        )

        val payloadlessCommands = setOf("ConnectCommand")

        describe("PcmAudio 제약은") {
            it("런타임이 거르는 1초분을 상한으로 갖는다") {
                root.at("/components/messages/PcmAudio/payload/maxLength").asInt() shouldBe
                    CaptureContract.SAMPLE_RATE * AsyncApiContract.PCM_SAMPLE_BYTES
            }

            it("런타임이 거르는 non-empty·짝수를 하한으로 갖는다") {
                root.at("/components/messages/PcmAudio/payload/minLength").asInt() shouldBe
                    AsyncApiContract.PCM_SAMPLE_BYTES
            }
        }

        describe("asyncapi.yml의 message는") {
            it("전부 WebSocket DocsTest에 등장한다") {
                val declared = root.path("components").path("messages").propertyNames().asSequence().toList()
                require(declared.isNotEmpty()) { "asyncapi.yml에서 components.messages를 못 읽었습니다." }

                val docsTests = RepoLayout.current.kotlinSources("test").asSequence()
                    .filter { it.name.endsWith("WebSocketDocsTest.kt") }
                    .map { stripComments(it.readText()) }
                    .toList()
                require(docsTests.isNotEmpty()) { "WebSocketDocsTest를 못 찾았습니다." }

                val unverified = declared
                    .filterNot { it in payloadlessCommands }
                    .filterNot { message -> docsTests.any { it.contains("\"$message\"") } }

                withClue(
                    "asyncapi.yml에 선언만 되고 WebSocketDocsTest에 없는 message: $unverified. " +
                        "DocsTest를 붙이거나 계약에서 지우세요. payload 없는 클라이언트 command라면 " +
                        "payloadlessCommands에 추가하고, 그 채널 주소를 assertChannelAddress로 검증하세요.",
                ) {
                    unverified.shouldBeEmpty()
                }
            }
        }

        describe("proposal 전달 계약은") {
            it("REST fixture와 proposal citation range schema 전체가 같다") {
                listOf(
                    "ProposalRevision",
                    "ProposalCitation",
                    "TranscriptAnalysisRunRange",
                    "RunId",
                ).forEach { schemaName ->
                    withClue("REST와 AsyncAPI의 $schemaName schema가 다릅니다.") {
                        root.at("/components/schemas/$schemaName") shouldBe restSchemas.path(schemaName)
                    }
                }
            }

            it("released TSID pattern을 공유한다") {
                root.at("/components/schemas/Tsid/pattern").asString() shouldBe DocsFixtures.TSID_PATTERN
            }

            it("best-effort와 REST recovery 및 정렬·dedup key를 숨기지 않는다") {
                val description = root.at("/operations/sendNoteTopicEvent/description").asString()

                listOf(
                    "guarantee: best-effort",
                    "publish order: run completion order, then change order within the run, run message last",
                    "RESOLVE fan-out order: send order",
                    "public message identity: proposal (proposalId, revision), run runId",
                    "proposal state dedup: (proposalId, revision)",
                    "batch dedup: runId",
                    "recovery: GET /v1/notes/{noteId}/proposals",
                ).forEach(description::shouldContain)
                description.shouldNotContain("at-least-once")
            }

            it("REST와 같은 proposal citation range 필드 및 enum을 유지한다") {
                val schemas = root.at("/components/schemas")
                schemas.at("/ProposalChangedPayload/required").texts() shouldContainExactly
                    listOf("type", "occurredAt", "proposal")
                schemas.at("/TranscriptAnalysisRunAppliedPayload/required").texts() shouldContainExactly
                    listOf("type", "occurredAt", "range")
                schemas.at("/ProposalRevision/required").texts() shouldContainExactly listOf(
                    "proposalId",
                    "revision",
                    "operation",
                    "revisionSource",
                    "kind",
                    "status",
                    "closeReason",
                    "content",
                    "createdSequence",
                    "lastEvidenceSequence",
                    "aiSemanticRevisionCount",
                    "resolvesProposalId",
                    "citations",
                )
                schemas.at("/ProposalCitation/required").texts() shouldContainExactly listOf(
                    "segmentId",
                    "sequence",
                    "startedAtMs",
                    "endedAtMs",
                    "text",
                    "role",
                )
                schemas.at("/TranscriptAnalysisRunRange/required").texts() shouldContainExactly listOf(
                    "runId",
                    "applyStatus",
                    "fromSequence",
                    "toSequence",
                    "fromStartedAtMs",
                    "toEndedAtMs",
                    "rawDeltaSaturated",
                    "semanticUnitSaturated",
                    "appliedAt",
                )
                schemas.at("/ProposalRevision/properties/operation/enum").texts() shouldContainExactly
                    listOf("CREATE", "AMEND", "CORRECT", "RETRACT", "RESOLVE")
                schemas.at("/ProposalRevision/properties/revisionSource/enum").texts() shouldContainExactly
                    listOf("LIVE")
                schemas.at("/ProposalRevision/oneOf").size() shouldBe 3
                schemas.at("/ProposalRevision/properties/resolvesProposalId/nullable").asBoolean() shouldBe
                    true
            }

            it("batch example의 저장 시각과 range appliedAt이 같다") {
                val payload = root.at("/components/messages/TranscriptAnalysisRunApplied/examples/0/payload")
                payload.path("occurredAt").asString() shouldBe payload.at("/range/appliedAt").asString()
            }
        }
    })

private fun tools.jackson.databind.JsonNode.texts(): List<String> = values().map { it.asString() }

private fun stripComments(source: String): String = source
    .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
    .lines()
    .joinToString("\n") { line ->
        val marker = generateSequence(line.indexOf("//")) { line.indexOf("//", it + 1) }
            .takeWhile { it >= 0 }
            .firstOrNull { line.take(it).count { char -> char == '"' } % 2 == 0 }
        marker?.let { line.take(it) } ?: line
    }
