package com.heymoa.support.docs.asyncapi

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import java.io.File

/**
 * `asyncapi.yml`에 선언된 message가 전부 WebSocket DocsTest에 등장하는지 확인한다.
 *
 * REST는 이 문제가 구조적으로 없다 — DocsTest가 없으면 계약에 경로가 아예 안 생긴다.
 * WebSocket은 `asyncapi.yml`이 **손으로 쓴 원본**이라 선언과 검증이 분리돼 있고, message를
 * 선언만 하고 테스트를 안 붙여도 아무것도 깨지지 않는다. 그 드리프트만 잡는다.
 *
 * "이 토큰을 쓰지 마라" 같은 금지 검사가 아니다. 눈으로 세기 어려운 어긋남을 세는 것이다.
 */
class AsyncApiMessageCoverageTest :
    DescribeSpec({
        // 브라우저 → 서버 command는 서버가 만드는 DTO가 없어 직렬화 대조 대상이 아니다.
        // 채널 주소(assertChannelAddress)와 프레임 제약(assertBinaryFrame)으로 검증한다.
        // 새 클라이언트 command를 추가하면 여기 적어야 하고, 그 순간 "검증은 어디서 하나"를
        // 한 번 묻게 된다 — 그게 이 목록의 값이다.
        val clientCommands = setOf("ConnectCommand", "PcmAudio", "CommitCommand", "StopCommand")

        describe("asyncapi.yml의 message는") {
            it("전부 WebSocket DocsTest에 등장한다") {
                val root = ObjectMapper(YAMLFactory()).readTree(File("asyncapi.yml"))
                val declared = root.path("components").path("messages").fieldNames().asSequence().toList()
                require(declared.isNotEmpty()) { "asyncapi.yml에서 components.messages를 못 읽었습니다." }

                val docsTests = File("src/test/kotlin").walk()
                    .filter { it.isFile && it.name.endsWith("WebSocketDocsTest.kt") }
                    .map { it.readText() }
                    .toList()
                require(docsTests.isNotEmpty()) { "WebSocketDocsTest를 못 찾았습니다." }

                val unverified = declared
                    .filterNot { it in clientCommands }
                    .filterNot { message -> docsTests.any { it.contains("\"$message\"") } }

                unverified.shouldBeEmpty()
            }
        }
    })
