package com.realillust.analysis.application

import com.realillust.analysis.application.exception.AnalysisNotFoundException
import com.realillust.analysis.domain.Analysis
import com.realillust.analysis.domain.AnalysisSource
import com.realillust.analysis.domain.AnalysisStatus
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import tools.jackson.databind.node.JsonNodeFactory
import java.util.*

class GetAnalysisDetailServiceTest :
    DescribeSpec({
        describe("분석 상세 조회") {
            it("분석 아이디와 조직 아이디가 일치하면 조회에 성공한다") {
                val repository = mockk<AnalysisRepository>()
                val service = GetAnalysisDetailService(repository)
                val analysisId = UUID.randomUUID()
                val targetAnalysis = Analysis(
                    publicId = analysisId,
                    organizationId = 100L,
                    apiKeyId = 1L,
                    source = AnalysisSource.API,
                    status = AnalysisStatus.RECEIVED,
                    requestPayload = JsonNodeFactory.instance.objectNode(),
                )
                every { repository.findByPublicId(analysisId) } returns targetAnalysis

                val result = service.getAnalysis(organizationId = 100L, analysisId = analysisId)

                result.analysisId shouldBe analysisId.toString()
                result.status shouldBe "RECEIVED"
            }

            it("분석 접수가 존재하지 않으면 예외를 던진다") {
                val repository = mockk<AnalysisRepository>()
                val service = GetAnalysisDetailService(repository)
                val analysisId = UUID.randomUUID()
                every { repository.findByPublicId(analysisId) } returns null

                shouldThrow<AnalysisNotFoundException> {
                    service.getAnalysis(organizationId = 100L, analysisId = analysisId)
                }
            }

            it("조직 아이디가 불일치하면 예외를 던진다") {
                val repository = mockk<AnalysisRepository>()
                val service = GetAnalysisDetailService(repository)
                val analysisId = UUID.randomUUID()
                val targetAnalysis = Analysis(
                    publicId = analysisId,
                    organizationId = 100L,
                    apiKeyId = 1L,
                    source = AnalysisSource.API,
                    status = AnalysisStatus.RECEIVED,
                    requestPayload = JsonNodeFactory.instance.objectNode(),
                )
                every { repository.findByPublicId(analysisId) } returns targetAnalysis

                shouldThrow<AnalysisNotFoundException> {
                    service.getAnalysis(organizationId = 999L, analysisId = analysisId)
                }
            }
        }
    })
