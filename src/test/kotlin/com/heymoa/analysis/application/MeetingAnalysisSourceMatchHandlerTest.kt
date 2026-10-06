package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisReceipt
import com.heymoa.analysis.application.dto.MeetingRegionReceipt
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingAnalysisSchema
import com.heymoa.analysis.domain.MeetingAnalysisStatus
import com.heymoa.analysis.domain.MeetingAnalysisStatus.RUNNING
import com.heymoa.analysis.domain.MeetingAnalysisStatus.TERMINAL
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.infra.ai.MeetingAnalysisRequestReader
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import tools.jackson.module.kotlin.jacksonMapperBuilder

private const val NOTE_ID = "0HZX2K7M9Q4AB"
private const val REQUEST_ID = "0HZX2K7M9Q4AR"

class MeetingAnalysisSourceMatchHandlerTest :
    DescribeSpec({
        val handler = MeetingAnalysisSourceMatchHandler(
            MeetingAnalysisRequestReader(jacksonMapperBuilder().findAndAddModules().build()),
        )
        val request = MeetingAnalysisRequest.create(
            REQUEST_ID,
            NOTE_ID,
            "0HZX2K7M9Q4AU",
            """{"schemaVersion":2,"requestId":"$REQUEST_ID","requestedRegions":["SUMMARY","RELATIONS"],""" +
                """"inputs":{"noteId":"$NOTE_ID","projectId":"0HZX2K7M9Q4AP","proposals":[],"utterances":[]}}""",
            listOf(MeetingAnalysisRegion.SUMMARY, MeetingAnalysisRegion.RELATIONS),
        )

        fun v2(status: MeetingAnalysisStatus, vararg regions: MeetingAnalysisRegion) = MeetingAnalysisReceipt(
            MeetingAnalysisSchema.V2,
            status,
            null,
            "0HZX2K7M9Q4AX",
            null,
            null,
            "v",
            null,
            regions.map { MeetingRegionReceipt(it, MeetingRegionStatus.SUCCEEDED) },
        )

        describe("판 2 영수증은 요청 행의 영역과 대조한다") {
            it("요청한 영역 그대로면 범위를 돌려준다") {
                handler.match(request, v2(TERMINAL, MeetingAnalysisRegion.SUMMARY, MeetingAnalysisRegion.RELATIONS))
                    .noteId shouldBe NOTE_ID
            }

            it("종결인데 영역이 다르면 충돌이다") {
                shouldThrow<MeetingAnalysisRequestConflictException> {
                    handler.match(request, v2(TERMINAL, MeetingAnalysisRegion.SUMMARY))
                }
            }

            it("판 2 요청에 판 없는 옛 콜백이 오면 충돌이다") {
                val legacy = v2(TERMINAL, MeetingAnalysisRegion.SUMMARY, MeetingAnalysisRegion.RELATIONS)
                    .copy(schemaVersion = null)
                shouldThrow<MeetingAnalysisRequestConflictException> { handler.match(request, legacy) }
            }

            it("중간 콜백은 요청한 영역의 일부면 받는다") {
                handler.match(request, v2(RUNNING, MeetingAnalysisRegion.RELATIONS)).noteId shouldBe NOTE_ID
            }

            it("영역 순서는 보지 않는다") {
                handler.match(request, v2(TERMINAL, MeetingAnalysisRegion.RELATIONS, MeetingAnalysisRegion.SUMMARY))
                    .noteId shouldBe NOTE_ID
                handler.match(request, v2(RUNNING, MeetingAnalysisRegion.RELATIONS, MeetingAnalysisRegion.SUMMARY))
                    .noteId shouldBe NOTE_ID
            }

            it("요청하지 않은 영역이나 같은 영역이 두 번 오면 충돌이다") {
                shouldThrow<MeetingAnalysisRequestConflictException> {
                    handler.match(request, v2(RUNNING, MeetingAnalysisRegion.ITEM_ENRICHMENT))
                }
                shouldThrow<MeetingAnalysisRequestConflictException> {
                    handler.match(request, v2(RUNNING, MeetingAnalysisRegion.SUMMARY, MeetingAnalysisRegion.SUMMARY))
                }
            }
        }
    })
