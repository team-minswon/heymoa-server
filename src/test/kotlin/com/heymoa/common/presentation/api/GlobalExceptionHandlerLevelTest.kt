package com.heymoa.common.presentation.api

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.auth.application.exception.InvalidRefreshTokenException
import com.heymoa.auth.application.exception.RefreshTokenFailureReason
import com.heymoa.common.domain.BaseException
import com.heymoa.common.presentation.api.response.AppErrorType
import com.heymoa.integration.application.exception.OAuthExchangeException
import com.heymoa.project.application.exception.ProjectAnalysisRequestNotFoundException
import com.heymoa.project.application.exception.ProjectAnalysisRequestSupersededException
import com.heymoa.project.application.exception.ProjectKnowledgeUnavailableException
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.slf4j.LoggerFactory
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.OptimisticLockingFailureException
import org.springframework.dao.PessimisticLockingFailureException
import org.springframework.dao.QueryTimeoutException
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.mock.http.MockHttpInputMessage
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.web.ErrorResponseException
import org.springframework.web.multipart.MultipartException
import org.springframework.web.servlet.resource.NoResourceFoundException

/**
 * 레벨은 **누가 고쳐야 하는가**로 정한다(APP-662).
 *
 * | 누가 | 레벨 |
 * |---|---|
 * | 화면. 예상된 4xx | INFO, 스택 없음 |
 * | 화면, 그러나 외부 연동 실패를 안고 왔다 (`logsStackTrace`) | WARN + 스택 |
 * | 인프라. 5xx 로 매핑된 업무 예외 | WARN |
 * | 우리. 캐치올 | ERROR + 스택 |
 *
 * 30일 핸들러 WARN 609건 중 428건이 재로그인(`InvalidRefreshTokenException`)과 봇의 경로
 * 스캔(`NoResourceFoundException`)이었다. 정상 흐름이 WARN 을 채우면 진짜 WARN 이 안 보인다.
 */
class GlobalExceptionHandlerLevelTest :
    DescribeSpec({
        val handler = GlobalExceptionHandler()
        val logger = LoggerFactory.getLogger(GlobalExceptionHandler::class.java) as Logger
        lateinit var appender: ListAppender<ILoggingEvent>

        beforeTest {
            appender = ListAppender<ILoggingEvent>().apply { start() }
            logger.addAppender(appender)
        }
        afterTest { logger.detachAppender(appender) }

        val request = MockHttpServletRequest("POST", "/v1/auth/refresh")

        describe("예상된 4xx 업무 예외는") {
            it("INFO 이고 스택이 없고 응답 코드는 그대로다") {
                val response = handler.handleBaseException(InvalidRefreshTokenException(), request)

                response.statusCode shouldBe HttpStatus.UNAUTHORIZED
                response.body.shouldNotBeNull().error.shouldNotBeNull().code shouldBe
                    AppErrorType.INVALID_REFRESH_TOKEN.name
                appender.list shouldHaveSize 1
                appender.list[0].level shouldBe Level.INFO
                appender.list[0].throwableProxy.shouldBeNull()
            }

            it("한 줄에 예외 이름·상태·메서드와 경로가 key=value 로 있다 — Loki 에서 바로 뽑힌다") {
                handler.handleBaseException(InvalidRefreshTokenException(), request)

                val message = appender.list[0].formattedMessage
                message shouldContain "exception=InvalidRefreshTokenException"
                message shouldContain "status=401"
                message shouldContain "method=POST"
                message shouldContain "uri=/v1/auth/refresh"
            }
        }

        describe("프로젝트 분석 요청 본문 조회가 404 일 때") {
            val internal = MockHttpServletRequest("GET", "/internal/v1/project-analyses/0HZX2K7M9Q4AR")

            it("밀림과 요청 없음은 같은 응답 코드를 주되 로그 줄의 예외 이름이 다르다") {
                val superseded = handler.handleBaseException(ProjectAnalysisRequestSupersededException(), internal)
                val supersededLine = appender.list.single().formattedMessage
                appender.list.clear()
                val missing = handler.handleBaseException(ProjectAnalysisRequestNotFoundException(), internal)
                val missingLine = appender.list.single().formattedMessage

                superseded.statusCode shouldBe HttpStatus.NOT_FOUND
                missing.statusCode shouldBe HttpStatus.NOT_FOUND
                superseded.body.shouldNotBeNull().error.shouldNotBeNull().code shouldBe
                    AppErrorType.PROJECT_ANALYSIS_REQUEST_NOT_FOUND.name
                missing.body.shouldNotBeNull().error.shouldNotBeNull().code shouldBe
                    AppErrorType.PROJECT_ANALYSIS_REQUEST_NOT_FOUND.name
                supersededLine shouldContain "exception=ProjectAnalysisRequestSupersededException"
                supersededLine shouldContain "status=404"
                missingLine shouldContain "exception=ProjectAnalysisRequestNotFoundException"
                missingLine shouldContain "status=404"
            }

            it("밀림도 예상된 4xx 라 INFO 이고 스택이 없다") {
                handler.handleBaseException(ProjectAnalysisRequestSupersededException(), internal)

                appender.list shouldHaveSize 1
                appender.list[0].level shouldBe Level.INFO
                appender.list[0].throwableProxy.shouldBeNull()
            }
        }

        describe("외부 연동 실패를 안고 온 업무 예외는") {
            it("WARN 이고 스택이 없다 — 외부 응답이 cause 에 실려 올 수 있어 예외 이름만 남긴다") {
                handler.handleBaseException(
                    OAuthExchangeException("토큰 교환 실패", RuntimeException("upstream-secret")),
                    request,
                )

                appender.list[0].level shouldBe Level.WARN
                appender.list[0].throwableProxy.shouldBeNull()
                appender.list[0].formattedMessage shouldContain "exception=OAuthExchangeException"
                appender.list[0].formattedMessage shouldContain "causeException=RuntimeException"
                appender.list[0].formattedMessage shouldNotContain "upstream-secret"
            }
        }

        describe("5xx 로 매핑된 업무 예외는") {
            it("WARN 이다 — 화면이 아니라 인프라 사정이다") {
                val response = handler.handleBaseException(ProjectKnowledgeUnavailableException(), request)

                response.statusCode shouldBe HttpStatus.SERVICE_UNAVAILABLE
                appender.list[0].level shouldBe Level.WARN
            }
        }

        describe("요청 형식 오류는") {
            it("본문 파싱 실패가 INFO 400 이다") {
                val e = HttpMessageNotReadableException("깨진 JSON", MockHttpInputMessage(ByteArray(0)))

                handler.handleBadRequest(e, request).statusCode shouldBe HttpStatus.BAD_REQUEST
                appender.list[0].level shouldBe Level.INFO
            }

            it("망가진 multipart 가 INFO 400 이다 — ErrorResponse 가 아니라서 캐치올 500 으로 떨어지고 있었다") {
                handler.handleBadRequest(MultipartException("the request was rejected"), request)
                    .statusCode shouldBe HttpStatus.BAD_REQUEST
                appender.list[0].level shouldBe Level.INFO
            }

            it("★ require 실패는 400 이 아니라 500 ERROR 다 — 우리 코드의 계약 위반이 클라이언트 잘못으로 위장하면 안 된다") {
                val response = handler.handleException(IllegalArgumentException("길이가 맞지 않습니다"), request)

                response.shouldNotBeNull().statusCode shouldBe HttpStatus.INTERNAL_SERVER_ERROR
                appender.list[0].level shouldBe Level.ERROR
            }

            it("없는 경로가 INFO 404 다 — 봇 스캔이 WARN 을 채우면 안 된다") {
                val e = NoResourceFoundException(HttpMethod.GET, "/wp-admin", "/wp-admin")

                handler.handleErrorResponse(e, request).statusCode shouldBe HttpStatus.NOT_FOUND
                appender.list[0].level shouldBe Level.INFO
            }
        }

        describe("일시적 인프라 실패는") {
            it("락 대기 실패가 503 WARN 이고 스택이 없다 — 다시 하면 되는데 500 은 「우리 버그」라는 뜻이다") {
                val response = handler.handleTransient(PessimisticLockingFailureException("lock wait"), request)

                response.statusCode shouldBe HttpStatus.SERVICE_UNAVAILABLE
                response.body.shouldNotBeNull().error.shouldNotBeNull().code shouldBe
                    AppErrorType.SERVICE_UNAVAILABLE.name
                appender.list[0].level shouldBe Level.WARN
                appender.list[0].throwableProxy.shouldBeNull()
            }

            it("쿼리 타임아웃도 503 이다") {
                handler.handleTransient(QueryTimeoutException("timeout"), request).statusCode shouldBe
                    HttpStatus.SERVICE_UNAVAILABLE
            }
        }

        describe("상태 충돌은") {
            it("낙관적 락 실패가 409 WARN 이고 스택이 없다 — TransientDataAccessException 아래 있지만 503 이 아니다") {
                val response = handler.handleConflict(OptimisticLockingFailureException("stale"), request)

                response.statusCode shouldBe HttpStatus.CONFLICT
                response.body.shouldNotBeNull().error.shouldNotBeNull().code shouldBe AppErrorType.CONFLICT.name
                appender.list[0].level shouldBe Level.WARN
                appender.list[0].throwableProxy.shouldBeNull()
            }

            it("캐치올까지 온 제약 위반은 500 ERROR 다 — 경합은 발생 지점이 업무 예외로 바꾸고, 여기 온 것은 데이터 결함이다") {
                val response = handler.handleException(DataIntegrityViolationException("null value in column"), request)

                response.shouldNotBeNull().statusCode shouldBe HttpStatus.INTERNAL_SERVER_ERROR
                appender.list[0].level shouldBe Level.ERROR
            }
        }

        describe("Spring 이 정한 상태는") {
            it("범용 코드가 없어도 그대로 낸다 — 406 을 400 으로 바꾸면 협상 실패와 잘못된 요청을 못 가른다") {
                val response = handler.handleErrorResponse(ErrorResponseException(HttpStatus.NOT_ACCEPTABLE), request)

                response.statusCode shouldBe HttpStatus.NOT_ACCEPTABLE
                response.body.shouldNotBeNull().error.shouldNotBeNull().code shouldBe AppErrorType.BAD_REQUEST.name
            }
        }

        describe("로그 한 줄은") {
            // 프레임워크 예외의 메시지는 거부된 값을 그대로 물고 온다. 경로 파라미터 자리에
            // 토큰이 잘못 실려 오면 그것이 Loki 에 남는다 — rule `logging` 의 「안 남깁니다」다.
            it("★ 거부된 요청 값을 안 싣는다 — 예외 이름·상태·경로까지만이다") {
                // 운영에서 오는 모양: 본문을 못 읽은 예외가 파싱에 실패한 조각을 메시지에 물고 온다.
                // 타입 변환 실패(`MethodArgumentTypeMismatchException`)도 거부된 값을 같은 자리에 싣는다.
                val rejected = "sk-live-0000-secret-value"
                val e = HttpMessageNotReadableException(
                    "JSON parse error: unexpected token \"$rejected\"",
                    MockHttpInputMessage(ByteArray(0)),
                )

                handler.handleBadRequest(e, request)

                val message = appender.list[0].formattedMessage
                message shouldNotContain rejected
                message shouldContain "exception=HttpMessageNotReadableException"
                message shouldContain "status=400"
                message shouldContain "method=POST"
                message shouldContain "uri=/v1/auth/refresh"
            }

            it("★ 업무 예외의 메시지도 안 싣는다 — 메시지에 사용자 값이 실려 올 수 있다. 예외 이름이 구분한다") {
                handler.handleBaseException(
                    InvalidRefreshTokenException(
                        "세션이 만료되었습니다 user-secret",
                        RuntimeException("token-secret"),
                        RefreshTokenFailureReason.EXPIRED,
                    ),
                    request,
                )

                appender.list[0].formattedMessage shouldContain "reason=EXPIRED"
                appender.list[0].formattedMessage shouldNotContain "token-secret"
                appender.list[0].throwableProxy.shouldBeNull()
                appender.list[0].formattedMessage shouldNotContain "user-secret"
                appender.list[0].formattedMessage shouldNotContain "세션이 만료되었습니다"
            }

            it("★ 5xx 매핑 누락의 ERROR 는 스택을 붙이고 줄에는 예외 이름과 상태가 있다") {
                handler.handleBaseException(UnmappedTestException(), request)

                appender.list[0].level shouldBe Level.ERROR
                appender.list[0].throwableProxy.shouldNotBeNull()
                appender.list[0].formattedMessage shouldContain "exception=UnmappedTestException"
                appender.list[0].formattedMessage shouldContain "status=500"
            }
        }
    })

private class UnmappedTestException : BaseException("매핑에 없는 예외")
