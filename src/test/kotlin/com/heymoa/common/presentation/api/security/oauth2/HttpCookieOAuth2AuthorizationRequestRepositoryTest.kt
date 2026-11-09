package com.heymoa.common.presentation.api.security.oauth2

import com.heymoa.shared.domain.Language
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import jakarta.servlet.http.Cookie
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest
import tools.jackson.module.kotlin.jacksonObjectMapper

private const val AUTH_COOKIE = "oauth2_auth_request"
private const val RETURN_TO_COOKIE = "oauth2_return_to"

class HttpCookieOAuth2AuthorizationRequestRepositoryTest :
    DescribeSpec({
        val repository = HttpCookieOAuth2AuthorizationRequestRepository(jacksonObjectMapper())

        fun sampleRequest(): OAuth2AuthorizationRequest = OAuth2AuthorizationRequest.authorizationCode()
            .authorizationUri("https://accounts.google.com/o/oauth2/v2/auth")
            .clientId("client-id")
            .redirectUri("https://app.heymoa.com/login/oauth2/code/google")
            .scopes(setOf("openid", "email", "profile"))
            .state("state-123")
            .additionalParameters(mapOf("access_type" to "offline"))
            .attributes(mapOf("registration_id" to "google"))
            .build()

        /** 응답에 추가된 특정 이름의 쿠키를 꺼낸다. */
        fun MockHttpServletResponse.cookie(name: String): Cookie? = cookies.firstOrNull { it.name == name }

        describe("인가 요청을 저장할 때") {
            it("콜백 state에 묶인 언어만 되살리고 모르는 언어는 저장하지 않는다") {
                for (language in listOf("en", "ko", "fr")) {
                    val response = MockHttpServletResponse()
                    repository.saveAuthorizationRequest(
                        sampleRequest(),
                        MockHttpServletRequest().apply {
                            setParameter("language", language)
                        },
                        response,
                    )
                    val callback = MockHttpServletRequest().apply {
                        setCookies(response.cookie(AUTH_COOKIE)!!)
                        setParameter("state", "state-123")
                    }
                    repository.language(callback) shouldBe
                        when (language) {
                            "en" -> Language.EN
                            "ko" -> Language.KO
                            else -> null
                        }
                    callback.setParameter("state", "wrong-state")
                    repository.language(callback).shouldBeNull()
                }
            }

            it("인가요청 쿠키와 returnTo 쿠키를 httpOnly·maxAge로 추가한다") {
                val request = MockHttpServletRequest().apply { setParameter("returnTo", "/workspaces/1") }
                val response = MockHttpServletResponse()

                repository.saveAuthorizationRequest(sampleRequest(), request, response)

                val authCookie = response.cookie(AUTH_COOKIE)!!
                authCookie.isHttpOnly shouldBe true
                authCookie.path shouldBe "/"
                authCookie.maxAge shouldBe 180
                response.cookie(RETURN_TO_COOKIE)!!.value shouldBe "/workspaces/1"
            }

            it("secure 요청이면 쿠키 secure 플래그를 켜고, 평문 요청이면 끈다") {
                val secureResponse = MockHttpServletResponse()
                repository.saveAuthorizationRequest(
                    sampleRequest(),
                    MockHttpServletRequest().apply { isSecure = true },
                    secureResponse,
                )
                secureResponse.cookie(AUTH_COOKIE)!!.secure shouldBe true

                val plainResponse = MockHttpServletResponse()
                repository.saveAuthorizationRequest(
                    sampleRequest(),
                    MockHttpServletRequest().apply { isSecure = false },
                    plainResponse,
                )
                plainResponse.cookie(AUTH_COOKIE)!!.secure shouldBe false
            }
        }

        describe("Desktop 요청을 분리할 때") {
            it("일반 웹 로그인은 버려진 Desktop ticket을 다시 사용하지 않는다") {
                val desktopResponse = MockHttpServletResponse()
                repository.saveAuthorizationRequest(
                    sampleRequest(),
                    MockHttpServletRequest().apply {
                        setParameter("desktopTicket", "t".repeat(43))
                    },
                    desktopResponse,
                )
                val desktopRequest = MockHttpServletRequest().apply {
                    setCookies(desktopResponse.cookie("oauth2_desktop_auth_request")!!)
                    setParameter("state", "state-123")
                }
                repository.loadAuthorizationRequest(desktopRequest)!!.attributes["desktopTicket"] shouldBe
                    "t".repeat(43)
                val webResponse = MockHttpServletResponse()
                repository.saveAuthorizationRequest(sampleRequest(), desktopRequest, webResponse)
                val webCallback = MockHttpServletRequest().apply { setCookies(webResponse.cookie(AUTH_COOKIE)!!) }
                repository.loadAuthorizationRequest(webCallback)!!.attributes["desktopTicket"].shouldBeNull()
            }
        }

        describe("returnTo를 정규화할 때 (오픈 리다이렉트 방지)") {
            // save가 request의 returnTo 파라미터를 정규화해 쿠키로 쓰므로, 그 쿠키 값으로 분기를 검증한다.
            fun normalizedFrom(raw: String?): String {
                val request = MockHttpServletRequest().apply { if (raw != null) setParameter("returnTo", raw) }
                val response = MockHttpServletResponse()
                repository.saveAuthorizationRequest(sampleRequest(), request, response)
                return response.cookie(RETURN_TO_COOKIE)!!.value
            }

            it("정상 절대경로는 그대로 통과한다") {
                normalizedFrom("/notes/42") shouldBe "/notes/42"
            }
            it("null·빈 값은 루트로 대체한다") {
                normalizedFrom(null) shouldBe "/"
                normalizedFrom("   ") shouldBe "/"
            }
            it("슬래시로 시작하지 않으면 루트로 대체한다") {
                normalizedFrom("https://evil.com") shouldBe "/"
            }
            it("스킴 상대(//host)는 루트로 대체한다") {
                normalizedFrom("//evil.com/path") shouldBe "/"
            }
            it("역슬래시·null 바이트가 섞이면 루트로 대체한다") {
                normalizedFrom("/path\\@evil.com") shouldBe "/"
                normalizedFrom("/path\u0000") shouldBe "/"
            }
        }

        describe("인가 요청을 불러올 때") {
            it("저장한 요청을 동등하게 복원한다 (직렬화 라운드트립)") {
                val original = sampleRequest()
                val saveResponse = MockHttpServletResponse()
                repository.saveAuthorizationRequest(original, MockHttpServletRequest(), saveResponse)

                val loadRequest = MockHttpServletRequest().apply { setCookies(saveResponse.cookie(AUTH_COOKIE)!!) }
                val loaded = repository.loadAuthorizationRequest(loadRequest)!!

                loaded.authorizationUri shouldBe original.authorizationUri
                loaded.clientId shouldBe original.clientId
                loaded.redirectUri shouldBe original.redirectUri
                loaded.scopes shouldBe original.scopes
                loaded.state shouldBe original.state
                loaded.additionalParameters shouldBe original.additionalParameters
                loaded.attributes shouldBe original.attributes
            }

            it("쿠키가 없으면 null을 반환한다") {
                repository.loadAuthorizationRequest(MockHttpServletRequest()).shouldBeNull()
            }

            it("손상된 쿠키 값이면 null을 반환한다") {
                val request = MockHttpServletRequest().apply { setCookies(Cookie(AUTH_COOKIE, "!!not-base64!!")) }
                repository.loadAuthorizationRequest(request).shouldBeNull()
            }
        }

        describe("인가 요청을 제거할 때") {
            it("존재하면 원본을 반환하고 두 쿠키를 만료시킨다") {
                val saveResponse = MockHttpServletResponse()
                repository.saveAuthorizationRequest(sampleRequest(), MockHttpServletRequest(), saveResponse)
                val request = MockHttpServletRequest().apply {
                    setCookies(saveResponse.cookie(AUTH_COOKIE)!!, saveResponse.cookie(RETURN_TO_COOKIE)!!)
                    setParameter("state", "state-123")
                }
                val response = MockHttpServletResponse()

                val removed = repository.removeAuthorizationRequest(request, response)

                removed!!.clientId shouldBe "client-id"
                response.cookie(AUTH_COOKIE)!!.maxAge shouldBe 0
                response.cookie(RETURN_TO_COOKIE)!!.maxAge shouldBe 0
            }

            it("Spring 제거 이후 success handler가 읽는 returnTo를 유지한다") {
                val saved = MockHttpServletResponse()
                repository.saveAuthorizationRequest(
                    sampleRequest(),
                    MockHttpServletRequest().apply { setParameter("returnTo", "/workspaces/1") },
                    saved,
                )
                val callback = MockHttpServletRequest().apply {
                    setCookies(*saved.cookies)
                    setParameter("state", "state-123")
                }
                repository.removeAuthorizationRequest(callback, MockHttpServletResponse())
                repository.loadReturnTo(callback) shouldBe "/workspaces/1"
            }

            it("없으면 null을 반환하고 아무 쿠키도 만료시키지 않는다") {
                val response = MockHttpServletResponse()
                repository.removeAuthorizationRequest(MockHttpServletRequest(), response).shouldBeNull()
                response.cookies.size shouldBe 0
            }
        }

        describe("returnTo를 불러올 때") {
            it("쿠키가 있으면 정규화해 반환하고, 없으면 루트를 반환한다") {
                val withCookie = MockHttpServletRequest().apply { setCookies(Cookie(RETURN_TO_COOKIE, "/reports")) }
                repository.loadReturnTo(withCookie) shouldBe "/reports"

                val tampered = MockHttpServletRequest().apply { setCookies(Cookie(RETURN_TO_COOKIE, "//evil.com")) }
                repository.loadReturnTo(tampered) shouldBe "/"

                repository.loadReturnTo(MockHttpServletRequest()) shouldBe "/"
            }
        }
    })
