package com.heymoa.common.presentation.api.security

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Profile
import org.springframework.core.env.Profiles
import org.springframework.core.env.StandardEnvironment

/**
 * actuator 체인은 `@Profile` 둘로 갈려 있다 — `dev` 는 진단 넷을 인증 없이 열고 나머지는
 * `health` 만 연다. **그 표현식이 뒤집히면 운영이 `/actuator/env` 를 통째로 연다.**
 *
 * yml 검사는 이걸 못 본다. 컨텍스트를 띄우는 검사도 `test` 프로필 하나만 지나므로 못 본다.
 * 그래서 스프링의 프로필 평가기에 직접 물어본다 — 문자열 비교가 아니라 표현식 평가라
 * `!prod` 로 잘못 쓰거나 `@Profile` 을 빼먹어도 잡힌다.
 */
class ActuatorChainProfileTest :
    DescribeSpec({
        val chains = SecurityConfig::class.java.declaredMethods
            .filter { it.isAnnotationPresent(Bean::class.java) && it.isAnnotationPresent(Profile::class.java) }
            .associate { it.name to Profiles.of(*it.getAnnotation(Profile::class.java).value) }

        fun environmentOf(vararg active: String) = StandardEnvironment().apply { setActiveProfiles(*active) }

        describe("actuator 체인은") {
            listOf(
                arrayOf("prod"),
                arrayOf("local"),
                arrayOf("test"),
                arrayOf("dev"),
                arrayOf("dev", "local"),
            ).forEach { active ->
                it("프로필 ${active.toList()} 에서 정확히 하나만 등록된다") {
                    val environment = environmentOf(*active)

                    chains.filterValues { environment.acceptsProfiles(it) }.keys shouldHaveSize 1
                }
            }

            it("진단을 여는 것은 dev 뿐이다") {
                val devOnly = chains.getValue("devActuatorSecurityFilterChain")

                environmentOf("prod").acceptsProfiles(devOnly) shouldBe false
                environmentOf("local").acceptsProfiles(devOnly) shouldBe false
                environmentOf("test").acceptsProfiles(devOnly) shouldBe false
            }
        }
    })
