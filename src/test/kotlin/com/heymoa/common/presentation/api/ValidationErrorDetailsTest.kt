package com.heymoa.common.presentation.api

import com.heymoa.common.presentation.api.response.AppErrorType
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import jakarta.validation.Validation
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.hibernate.validator.HibernateValidator
import org.springframework.core.MethodParameter
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.validation.BeanPropertyBindingResult
import org.springframework.validation.FieldError
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.servlet.resource.NoResourceFoundException
import java.util.Locale

private const val REJECTED = "sk-live-0000-secret-value"

/**
 * ★ **틀린 칸을 알려 주지 않으면 화면은 아무것도 못 한다.**
 *
 * 오류 봉투에 `details` 자리가 있고 계약도 그것을 선언하는데, 검증 실패가 타는 핸들러가 채우는
 * 코드를 가진 적이 없었다 — 문서화된 400 예시가 전부 `details: null` 이었다(APP-669).
 *
 * 값이 새지 않는 것이 이 변경의 조건이다. APP-662 에서 **로그의** 예외 메시지를 통째로 뺀 이유가
 * 그것이 거부된 값을 물고 오기 때문인데, 응답은 로그보다 더 넓게 퍼진다. 싣는 것은 **위반
 * 메시지**이지 예외 메시지가 아니다.
 */
class ValidationErrorDetailsTest :
    DescribeSpec({
        val handler = GlobalExceptionHandler()
        val request = MockHttpServletRequest("POST", "/v1/workspaces")

        fun bindingFailure(vararg errors: Pair<String, String>): MethodArgumentNotValidException {
            val target = object {
                val name = ""
                val description = ""
            }
            val binding = BeanPropertyBindingResult(target, "createWorkspaceRequest")
            errors.forEach { (field, message) ->
                binding.addError(FieldError("createWorkspaceRequest", field, REJECTED, false, null, null, message))
            }
            val parameter = MethodParameter(
                ValidationErrorDetailsTest::class.java.declaredMethods.first(),
                -1,
            )
            return MethodArgumentNotValidException(parameter, binding)
        }

        describe("본문 검증이 실패하면") {
            it("★ 틀린 칸과 이유가 details 로 나간다") {
                val response = handler.handleErrorResponse(
                    bindingFailure("name" to "비울 수 없습니다.", "description" to "길이가 상한을 넘습니다."),
                    request,
                )

                response.statusCode shouldBe HttpStatus.BAD_REQUEST
                val details = response.body.shouldNotBeNull().error.shouldNotBeNull().details.shouldNotBeNull()
                details.map { it.field to it.message } shouldContainExactly listOf(
                    "description" to "길이가 상한을 넘습니다.",
                    "name" to "비울 수 없습니다.",
                )
            }

            it("★ 거부된 값은 안 싣는다 — 응답은 로그보다 넓게 퍼진다") {
                val response = handler.handleErrorResponse(bindingFailure("name" to "비울 수 없습니다."), request)

                val details = response.body.shouldNotBeNull().error.shouldNotBeNull().details.shouldNotBeNull()
                details.single().message shouldNotContain REJECTED
                details.single().field shouldNotContain REJECTED
            }

            it("★ 순서가 고정이다 — 안 그러면 계약 생성물이 실행마다 흔들린다") {
                val first = handler.handleErrorResponse(
                    bindingFailure("name" to "가", "description" to "나", "role" to "다"),
                    request,
                ).body.shouldNotBeNull().error.shouldNotBeNull().details.shouldNotBeNull().map { it.field }
                val second = handler.handleErrorResponse(
                    bindingFailure("role" to "다", "name" to "가", "description" to "나"),
                    request,
                ).body.shouldNotBeNull().error.shouldNotBeNull().details.shouldNotBeNull().map { it.field }

                first shouldContainExactly second
            }

            it("오류 코드와 상태는 그대로다") {
                val response = handler.handleErrorResponse(bindingFailure("name" to "비울 수 없습니다."), request)

                response.statusCode shouldBe HttpStatus.BAD_REQUEST
                response.body.shouldNotBeNull().error.shouldNotBeNull().code shouldBe AppErrorType.BAD_REQUEST.name
            }
        }

        describe("검증이 아닌 오류는") {
            it("details 가 없다 — 이 자리는 요청 필드 검증 전용이다") {
                val response = handler.handleErrorResponse(
                    NoResourceFoundException(HttpMethod.GET, "/wp-admin", "/wp-admin"),
                    request,
                )

                response.body.shouldNotBeNull().error.shouldNotBeNull().details.shouldBeNull()
            }
        }

        describe("표준 제약의 위반 메시지는") {
            data class Sample(
                @field:NotBlank val name: String,
                @field:NotEmpty val tags: List<String>,
                @field:NotNull val owner: String?,
                @field:Size(max = 5) val nickname: String,
                @field:Min(1) val page: Int,
                @field:Max(10) val size: Int,
                @field:Email val email: String,
                @field:Pattern(regexp = "^[A-Za-z0-9_-]{1,64}$") val token: String,
            )

            val validator = Validation.byProvider(HibernateValidator::class.java).configure()
                .defaultLocale(Locale.KOREAN).buildValidatorFactory().validator
            val violations = validator
                .validate(Sample("", emptyList(), null, "너무긴닉네임입니다", 0, 11, "not-an-email", "!!!"))
                .associate { it.propertyPath.toString() to it.message }

            // 문장을 박는다. `"must" 가 없다`로 두면 다른 로케일로 폴백해도 통과해서, 이 검사가
            // 지키려는 것(번들이 실제로 먹혔나)을 못 지킨다.
            listOf(
                "name" to "비울 수 없습니다.",
                "tags" to "비울 수 없습니다.",
                "owner" to "값이 필요합니다.",
                "nickname" to "길이는 0~5 여야 합니다.",
                "page" to "1 이상이어야 합니다.",
                "size" to "10 이하여야 합니다.",
                "email" to "이메일 형식이 아닙니다.",
                "token" to "형식이 올바르지 않습니다.",
            ).forEach { (field, message) ->
                it("★ $field 은 우리 문장으로 나온다 — JVM 로케일과 무관하다") {
                    violations.getValue(field) shouldBe message
                }
            }

            it("★ Pattern 이 정규식을 응답에 안 싣는다") {
                violations.getValue("token") shouldNotContain "["
            }
        }
    })
