package com.heymoa.analysis.infra.ai

import com.heymoa.analysis.application.dto.MeetingAnalysisSource
import com.heymoa.analysis.application.dto.PriorNote
import com.heymoa.analysis.domain.MeetingAnalysisStage
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.note.domain.Agenda
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalStatus
import com.heymoa.shared.infra.AnalysisProperties
import com.heymoa.transcription.application.dto.TranscriptSegmentProjection
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonMapperBuilder
import java.net.URI
import java.time.Instant

private const val NOTE_ID = "0HZX2K7M9Q4AB"

class MeetingAnalysisPayloadFactoryTest :
    DescribeSpec({
        val mapper = jacksonMapperBuilder().findAndAddModules().build()
        val factory = MeetingAnalysisPayloadFactory(
            mapper,
            AnalysisProperties(AnalysisProperties.AiProperties(URI.create("http://ai"), URI.create("http://server"))),
        )
        val diarized = MeetingAnalysisSource(
            NOTE_ID,
            "0HZX2K7M9Q4AP",
            "0HZX2K7M9Q4AW",
            3,
            MeetingStatus.ENDED,
            Instant.parse("2026-10-06T01:00:00Z"),
            MeetingAnalysisSource.Contents(
                utterances = listOf(
                    TranscriptSegmentProjection("0HZX2K7M9Q4AS", "0HZX2K7M9Q4AT", 1, "말", 0, 10, "S1", null),
                ),
                proposals = emptyList(),
                runs = emptyList(),
                diarization = MeetingAnalysisSource.Diarization(DiarizationOutcome.SUCCEEDED, listOf("0HZX2K7M9Q4AS")),
                labelAssignments = emptyList(),
                participants = emptyList(),
                agendas = emptyList(),
            ),
        )

        fun regions(body: JsonNode) = (0 until body["requestedRegions"].size()).map {
            body["requestedRegions"][it].stringValue()
        }

        fun body(stage: MeetingAnalysisStage) =
            mapper.readTree(factory.create("0HZX2K7M9Q4AR", diarized, "0HZX2K7M9Q4AU", stage))

        describe("회의 언어") {
            it("언어는 최상위에만 싣고 입력 사실은 바꾸지 않습니다") {
                val english = mapper.readTree(
                    factory.create(
                        "0HZX2K7M9Q4AR",
                        diarized.copy(language = Language.EN),
                        "0HZX2K7M9Q4AU",
                        MeetingAnalysisStage.SUMMARY_FIRST,
                    ),
                )
                val legacy = body(MeetingAnalysisStage.SUMMARY_FIRST)
                english["language"].stringValue() shouldBe "en"
                english["inputs"] shouldBe legacy["inputs"]
                legacy.has("language") shouldBe false
            }
        }

        describe("요청 A") {
            it("판 2 로 요약을 요청하고 화자 처리 전으로 보낸다") {
                val body = body(MeetingAnalysisStage.SUMMARY_FIRST)
                val read = body["inputs"]["read"]

                body["schemaVersion"].intValue() shouldBe 2
                regions(body) shouldContainExactly listOf("SUMMARY")
                read["speakersProcessed"].booleanValue() shouldBe false
                read["speakerSourceSegmentIds"].isNull shouldBe true
                body["inputs"]["utterances"][0]["speakerId"].isNull shouldBe true
                body["inputs"]["speakers"].size() shouldBe 0
                listOf("transcriptRevision", "speakerRevision", "speakerSourceRevision", "complete", "consistent")
                    .map { read.has(it) } shouldContainExactly listOf(false, false, false, false, false)
            }
        }

        describe("앞선 노트") {
            val prior = PriorNote(
                "0HZX2K7M9Q4P1",
                Instant.parse("2026-10-01T01:00:00Z"),
                listOf(Agenda("0HZX2K7M9Q4G1", "0HZX2K7M9Q4P1", "배포", true, listOf("0HZX2K7M9Q4X1"))),
                listOf(
                    PriorNote.Proposal(
                        "0HZX2K7M9Q4X1",
                        2,
                        ProposalKind.DECISION,
                        "화요일에 배포한다",
                        ProposalStatus.OPEN,
                        listOf(PriorNote.Evidence(7, "label:S1", "화요일로 하죠")),
                    ),
                ),
                listOf(PriorNote.Speaker("label:S1", "홍길동")),
            )

            it("판 2 의 RELATIONS 를 요청하면 합의한 모양으로 싣고 그렇지 않으면 싣지 않는다") {
                val inputs = mapper.readTree(
                    factory.create(
                        "0HZX2K7M9Q4AR",
                        diarized,
                        "0HZX2K7M9Q4AU",
                        MeetingAnalysisStage.SUMMARY_FIRST,
                        listOf(prior),
                    ),
                )["inputs"]
                val note = inputs["priorNotes"][0]

                note["noteId"].stringValue() shouldBe "0HZX2K7M9Q4P1"
                note["startedAt"].stringValue() shouldBe "2026-10-01T01:00:00Z"
                note["agendas"][0]["agendaId"].stringValue() shouldBe "0HZX2K7M9Q4G1"
                note["agendas"][0]["openItems"].size() shouldBe 0
                note["proposals"][0]["reference"]["revision"].longValue() shouldBe 2
                note["proposals"][0]["evidence"][0]["speakerId"].stringValue() shouldBe "label:S1"
                note["speakers"][0]["name"].stringValue() shouldBe "홍길동"
                note["proposals"][0]["evidence"][0]["sequence"].longValue() shouldBe 7

                val enrichment = mapper.readTree(
                    factory.create(
                        "0HZX2K7M9Q4AR",
                        diarized,
                        "0HZX2K7M9Q4AU",
                        MeetingAnalysisStage.ITEM_ENRICHMENT,
                        listOf(prior),
                    ),
                )["inputs"]
                enrichment.has("priorNotes") shouldBe true
            }

            it("새 입력 전송을 켜기 전에는 옛 AI 가 거절하는 선택 필드를 생략한다") {
                val linked = prior.copy(
                    previousAgendas = mapOf(
                        "0HZX2K7M9Q4G1" to PriorNote.AgendaReference("0HZX2K7M9Q4P0", "0HZX2K7M9Q4G0"),
                    ),
                    proposals = prior.proposals.map {
                        it.copy(
                            kind = ProposalKind.ACTION_ITEM,
                            taskStatus = KnowledgeTaskStatus.COMPLETED,
                        )
                    },
                )
                for (enabled in listOf(false, true)) {
                    val configured = MeetingAnalysisPayloadFactory(
                        mapper,
                        AnalysisProperties(
                            AnalysisProperties.AiProperties(URI("http://ai"), URI("http://server")),
                            finalSummaryInputs = enabled,
                        ),
                    )
                    val input = mapper.readTree(
                        configured.create(
                            "0HZX2K7M9Q4AR",
                            diarized,
                            "0HZX2K7M9Q4AU",
                            MeetingAnalysisStage.SUMMARY_FIRST,
                            listOf(linked),
                        ),
                    )["inputs"]["priorNotes"][0]
                    input["agendas"][0].has("previous") shouldBe enabled
                    input["proposals"][0].has("taskStatus") shouldBe enabled
                    if (enabled) input["proposals"][0]["taskStatus"].stringValue() shouldBe "COMPLETED"
                }
            }

            it("앞선 노트가 없으면 키를 싣지 않는다(옛 heymoa-ai 가 모르는 칸을 거절한다)") {
                val inputs = mapper.readTree(
                    factory.create(
                        "0HZX2K7M9Q4AR",
                        diarized,
                        "0HZX2K7M9Q4AU",
                        MeetingAnalysisStage.SUMMARY_FIRST,
                        emptyList(),
                    ),
                )["inputs"]

                inputs.has("priorNotes") shouldBe false
            }
        }

        describe("요청 B") {
            it("판 2 로 관계와 담당을 요청하고 화자 칸을 싣는다") {
                val body = body(MeetingAnalysisStage.ITEM_ENRICHMENT)

                regions(body) shouldContainExactly listOf("RELATIONS", "ITEM_ENRICHMENT")
                body["inputs"]["read"]["speakersProcessed"].booleanValue() shouldBe true
                body["inputs"]["utterances"][0]["speakerId"].stringValue() shouldBe "label:S1"
            }
        }

        describe("화자 출처 줄") {
            it("화자 분리가 성공했어도 출처 줄이 없거나 전체 발화와 다르면 화자 처리 전으로 보낸다") {
                val drifted = listOf(null, emptyList(), listOf("0HZX2K7M9Q4AZ")).map { ids ->
                    diarized.copy(
                        contents = diarized.contents.copy(
                            diarization = MeetingAnalysisSource.Diarization(DiarizationOutcome.SUCCEEDED, ids),
                        ),
                    )
                }
                drifted.flatMap {
                    listOf(it to MeetingAnalysisStage.ITEM_ENRICHMENT, it to MeetingAnalysisStage.LEGACY)
                }
                    .forEach { (source, stage) ->
                        val read = mapper.readTree(
                            factory.create("0HZX2K7M9Q4AR", source, "0HZX2K7M9Q4AU", stage),
                        )["inputs"]["read"]
                        read["speakersProcessed"].booleanValue() shouldBe false
                        read["speakerSourceSegmentIds"].isNull shouldBe true
                    }
            }

            it("화자 처리를 했으면 출처 줄을 싣는다") {
                body(
                    MeetingAnalysisStage.ITEM_ENRICHMENT,
                )["inputs"]["read"]["speakerSourceSegmentIds"][0].stringValue() shouldBe
                    "0HZX2K7M9Q4AS"
            }
        }

        describe("옛 요청") {
            it("판 없이 옛 영역 셋과 옛 칸을 그대로 싣는다") {
                val body = body(MeetingAnalysisStage.LEGACY)

                body.has("schemaVersion") shouldBe false
                regions(body) shouldContainExactly
                    listOf("RELATIONS", "EVALUATION", "SUMMARY", "ITEM_ENRICHMENT")
                body["inputs"]["read"]["complete"].booleanValue() shouldBe true
            }
        }
    })
