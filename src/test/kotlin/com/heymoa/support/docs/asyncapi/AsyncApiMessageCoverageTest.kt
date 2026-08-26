package com.heymoa.support.docs.asyncapi

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.transcription.domain.CaptureContract
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

/**
 * `asyncapi.yml`에 선언된 message가 전부 WebSocket DocsTest에 등장하는지 확인한다.
 *
 * REST는 이 문제가 구조적으로 없다 — DocsTest가 없으면 계약에 경로가 아예 안 생긴다.
 * WebSocket은 `asyncapi.yml`이 **손으로 쓴 원본**이라 선언과 검증이 분리돼 있고, message를
 * 선언만 하고 테스트를 안 붙여도 아무것도 깨지지 않는다. 그 드리프트만 잡는다.
 *
 * "이 토큰을 쓰지 마라" 같은 금지 검사가 아니다. 눈으로 세기 어려운 어긋남을 세는 것이다.
 *
 * **한계** — 소스 텍스트에서 message 이름을 찾는다. 주석은 걷어내지만(그러지 않으면 TODO 한
 * 줄로 통과했다) 문자열 리터럴이 실제로 호출 인자인지까지는 보지 않는다. 런타임에 호출을
 * 계측하는 쪽이 정확하지만, 그러면 `--tests` 로 일부만 돌릴 때 거짓 실패가 난다.
 */
class AsyncApiMessageCoverageTest :
    DescribeSpec({
        val yamlMapper = ObjectMapper(YAMLFactory())
        val root = yamlMapper.readTree(File("asyncapi.yml"))
        val restSchemas = yamlMapper.readTree(
            File("src/test/resources/openapi/context-classification-schemas.yml")
                .readText()
                .replace("__REF__", "${'$'}ref"),
        )

        // payload가 아예 없는 브라우저 → 서버 command. `StopCommand` 는 finalChunkSeq 를 싣게
        // 되어 여기서 빠졌고, `CommitCommand` 는 계약에서 통째로 사라졌다 (APP-416). 검증할 스키마가 없어 대조 대상이 아니고,
        // 채널 주소는 assertChannelAddress가 본다. `PcmAudio`는 숫자 제약이 있어 여기 없다 —
        // assertBinaryFrame이 계약에서 읽어 대조한다.
        val payloadlessCommands = setOf("ConnectCommand")

        describe("PcmAudio 제약은") {
            // 계약의 숫자가 런타임과 갈리면 계약이 거짓말이 된다. assertBinaryFrame은 계약을 읽어
            // 쓰기만 하므로 계약이 틀린 값이어도 통과한다 — 런타임과의 대조는 여기서 한다.
            it("런타임이 거르는 1초분을 상한으로 갖는다") {
                // TranscriptionStreamHandler: min(websocket 상한, SAMPLE_RATE × PCM16 2byte)
                root.at("/components/messages/PcmAudio/payload/maxLength").asInt() shouldBe
                    CaptureContract.SAMPLE_RATE * AsyncApiContract.PCM_SAMPLE_BYTES
            }

            it("런타임이 거르는 non-empty·짝수를 하한으로 갖는다") {
                // 런타임은 isNotEmpty() && size % 2 == 0 으로 거르므로 실효 하한이 한 샘플이다.
                root.at("/components/messages/PcmAudio/payload/minLength").asInt() shouldBe
                    AsyncApiContract.PCM_SAMPLE_BYTES
            }
        }

        describe("asyncapi.yml의 message는") {
            it("전부 WebSocket DocsTest에 등장한다") {
                val declared = root.path("components").path("messages").fieldNames().asSequence().toList()
                require(declared.isNotEmpty()) { "asyncapi.yml에서 components.messages를 못 읽었습니다." }

                val docsTests = File("src/test/kotlin").walk()
                    .filter { it.isFile && it.name.endsWith("WebSocketDocsTest.kt") }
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

        describe("context candidate 전달 계약은") {
            it("REST fixture와 candidate evidence range schema 전체가 같다") {
                // 참조되는 쪽(RunKey)까지 넣는다. $ref 문자열만 대조하면 가리키는 스키마가 갈라져도
                // 두 계약이 같아 보인다 — 실제로 runKey 가 opaque 로 남아 있는 것을 못 잡았다.
                listOf(
                    "ContextCandidateRevision",
                    "ContextCandidateEvidence",
                    "ContextClassificationAppliedRange",
                    "RunKey",
                ).forEach { schemaName ->
                    withClue("REST와 AsyncAPI의 $schemaName schema가 다릅니다.") {
                        root.at("/components/schemas/$schemaName") shouldBe restSchemas.path(schemaName)
                    }
                }
            }

            it("released TSID pattern을 공유한다") {
                root.at("/components/schemas/Tsid/pattern").asText() shouldBe DocsFixtures.TSID_PATTERN
            }

            it("best-effort와 REST recovery 및 정렬·dedup key를 숨기지 않는다") {
                val description = root.at("/operations/sendNoteTopicEvent/description").asText()

                listOf(
                    "guarantee: best-effort",
                    "outbox order: (occurredAt, eventId)",
                    "RESOLVE fan-out order: changeOrdinal",
                    "RESOLVE changes are synchronously published in ascending changeOrdinal order",
                    "public message identity: (eventId, changeOrdinal)",
                    "candidate state dedup: (candidateId, revision)",
                    "batch dedup: eventId",
                    "recovery: GET /v1/notes/{noteId}/context-candidates",
                ).forEach(description::shouldContain)
                description.shouldNotContain("at-least-once")
            }

            it("REST와 같은 candidate evidence range 필드 및 enum을 유지한다") {
                val schemas = root.at("/components/schemas")
                schemas.at("/ContextCandidateChangedPayload/required").texts() shouldContainExactly
                    listOf("type", "eventId", "changeOrdinal", "occurredAt", "candidate")
                schemas.at("/ContextClassificationBatchAppliedPayload/required").texts() shouldContainExactly
                    listOf("type", "eventId", "occurredAt", "range")
                schemas.at("/ContextCandidateRevision/required").texts() shouldContainExactly listOf(
                    "candidateId",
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
                    "resolvesCandidateId",
                    "evidence",
                )
                schemas.at("/ContextCandidateEvidence/required").texts() shouldContainExactly listOf(
                    "segmentId",
                    "sequence",
                    "startedAtMs",
                    "endedAtMs",
                    "text",
                    "role",
                )
                schemas.at("/ContextClassificationAppliedRange/required").texts() shouldContainExactly listOf(
                    "runKey",
                    "applyStatus",
                    "fromSequence",
                    "toSequence",
                    "fromStartedAtMs",
                    "toEndedAtMs",
                    "rawDeltaSaturated",
                    "semanticUnitSaturated",
                    "appliedAt",
                )
                schemas.at("/ContextCandidateRevision/properties/operation/enum").texts() shouldContainExactly
                    listOf("CREATE", "AMEND", "CORRECT", "RETRACT", "RESOLVE")
                schemas.at("/ContextCandidateRevision/properties/revisionSource/enum").texts() shouldContainExactly
                    listOf("LIVE")
                schemas.at("/ContextCandidateRevision/oneOf").size() shouldBe 3
                schemas.at("/ContextCandidateRevision/properties/resolvesCandidateId/nullable").asBoolean() shouldBe
                    true
            }

            it("batch example의 저장 시각과 range appliedAt이 같다") {
                val payload = root.at("/components/messages/ContextClassificationBatchApplied/examples/0/payload")
                payload.path("occurredAt").asText() shouldBe payload.at("/range/appliedAt").asText()
            }
        }
    })

private fun com.fasterxml.jackson.databind.JsonNode.texts(): List<String> = map { it.asText() }

/**
 * 주석에 이름만 적어 두고 통과시키는 우회를 막는다.
 *
 * `//`를 무조건 자르면 `"https://..."` 같은 문자열이 잘린다. 그래서 `//` 앞의 인용부호 수가
 * 짝수일 때(= 문자열 밖일 때)만 자른다.
 */
private fun stripComments(source: String): String = source
    .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
    .lines()
    .joinToString("\n") { line ->
        val marker = generateSequence(line.indexOf("//")) { line.indexOf("//", it + 1) }
            .takeWhile { it >= 0 }
            .firstOrNull { line.take(it).count { char -> char == '"' } % 2 == 0 }
        marker?.let { line.take(it) } ?: line
    }
