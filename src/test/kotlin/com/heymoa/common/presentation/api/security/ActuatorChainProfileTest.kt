package com.heymoa.common.presentation.api.security

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Profile
import org.springframework.core.env.Profiles
import org.springframework.core.env.StandardEnvironment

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
