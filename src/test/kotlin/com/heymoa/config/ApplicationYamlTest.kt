package com.heymoa.config

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldNotBeEmpty
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.io.ClassPathResource

/**
 * prod yml 의 `spring:` 을 두 번 쓴 적이 있다. 로컬·검사는 그 파일을 안 읽어서 전부 초록이었고,
 * Fargate 에서 기동 15초 만에 `DuplicateKeyException` 으로 죽고 나서야 드러났다.
 * 배포해 봐야 아는 종류의 오류를 여기서 끝낸다.
 */
class ApplicationYamlTest :
    DescribeSpec({
        describe("설정 yml 을 읽으면") {
            listOf("application.yml", "application-local.yml", "application-prod.yml").forEach { name ->
                it("$name 은 중복 키 없이 로드된다") {
                    YamlPropertySourceLoader().load(name, ClassPathResource(name)).shouldNotBeEmpty()
                }
            }
        }
    })
