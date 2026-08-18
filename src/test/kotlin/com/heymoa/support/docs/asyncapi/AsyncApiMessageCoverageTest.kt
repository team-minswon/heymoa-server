package com.heymoa.support.docs.asyncapi

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import com.heymoa.transcription.infra.elevenlabs.ElevenLabsRealtimeMessageCodec
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import java.io.File

/**
 * `asyncapi.yml`에 선언된 message가 전부 WebSocket DocsTest에 등장하는지 확인한다.
 *
 * REST는 이 문제가 구조적으로 없다 — DocsTest가 없으면 계약에 경로가 아예 안 생긴다.
 * WebSocket은 `asyncapi.yml`이 **손으로 쓴 원본**이라 선언과 검증이 분리돼 있고, message를
 * 선언만 하고 테스트를 안 붙여도 아무것도 깨지지 않는다. 그 드리프트만 잡는다.
 *
 * "이 토큰을 쓰지 마라" 같은 금지 검사가 아니다. 눈으로 세기 어려운 어긋남을 세는 것이다.
 *
 * **한계** — 소스 텍스트에서 message 이름을 찾는다. 주석은 걷어내지만(그러지 않으면 TODO 한
 * 줄로 통과했다) 문자열 리터럴이 실제로 호출 인자인지까지는 보지 않는다. 런타임에 호출을
 * 계측하는 쪽이 정확하지만, 그러면 `--tests` 로 일부만 돌릴 때 거짓 실패가 난다.
 */
class AsyncApiMessageCoverageTest :
    DescribeSpec({
        val root = ObjectMapper(YAMLFactory()).readTree(File("asyncapi.yml"))

        // payload가 아예 없는 브라우저 → 서버 command. `StopCommand` 는 finalChunkSeq 를 싣게
        // 되어 여기서 빠졌고, `CommitCommand` 는 계약에서 통째로 사라졌다 (APP-416). 검증할 스키마가 없어 대조 대상이 아니고,
        // 채널 주소는 assertChannelAddress가 본다. `PcmAudio`는 숫자 제약이 있어 여기 없다 —
        // assertBinaryFrame이 계약에서 읽어 대조한다.
        val payloadlessCommands = setOf("ConnectCommand")

        describe("PcmAudio 제약은") {
            // 계약의 숫자가 런타임과 갈리면 계약이 거짓말이 된다. assertBinaryFrame은 계약을 읽어
            // 쓰기만 하므로 계약이 틀린 값이어도 통과한다 — 런타임과의 대조는 여기서 한다.
            it("런타임이 거르는 1초분을 상한으로 갖는다") {
                // TranscriptionStreamHandler: min(websocket 상한, SAMPLE_RATE × PCM16 2byte)
                root.at("/components/messages/PcmAudio/payload/maxLength").asInt() shouldBe
                    ElevenLabsRealtimeMessageCodec.SAMPLE_RATE * AsyncApiContract.PCM_SAMPLE_BYTES
            }

            it("런타임이 거르는 non-empty·짝수를 하한으로 갖는다") {
                // 런타임은 isNotEmpty() && size % 2 == 0 으로 거르므로 실효 하한이 한 샘플이다.
                root.at("/components/messages/PcmAudio/payload/minLength").asInt() shouldBe
                    AsyncApiContract.PCM_SAMPLE_BYTES
            }
        }

        describe("asyncapi.yml의 message는") {
            it("전부 WebSocket DocsTest에 등장한다") {
                val declared = root.path("components").path("messages").fieldNames().asSequence().toList()
                require(declared.isNotEmpty()) { "asyncapi.yml에서 components.messages를 못 읽었습니다." }

                val docsTests = File("src/test/kotlin").walk()
                    .filter { it.isFile && it.name.endsWith("WebSocketDocsTest.kt") }
                    .map { stripComments(it.readText()) }
                    .toList()
                require(docsTests.isNotEmpty()) { "WebSocketDocsTest를 못 찾았습니다." }

                val unverified = declared
                    .filterNot { it in payloadlessCommands }
                    .filterNot { message -> docsTests.any { it.contains("\"$message\"") } }

                withClue(
                    "asyncapi.yml에 선언만 되고 WebSocketDocsTest에 없는 message: $unverified. " +
                        "DocsTest를 붙이거나 계약에서 지우세요. payload 없는 클라이언트 command라면 " +
                        "payloadlessCommands에 추가하고, 그 채널 주소를 assertChannelAddress로 검증하세요.",
                ) {
                    unverified.shouldBeEmpty()
                }
            }
        }
    })

/**
 * 주석에 이름만 적어 두고 통과시키는 우회를 막는다.
 *
 * `//`를 무조건 자르면 `"https://..."` 같은 문자열이 잘린다. 그래서 `//` 앞의 인용부호 수가
 * 짝수일 때(= 문자열 밖일 때)만 자른다.
 */
private fun stripComments(source: String): String = source
    .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
    .lines()
    .joinToString("\n") { line ->
        val marker = generateSequence(line.indexOf("//")) { line.indexOf("//", it + 1) }
            .takeWhile { it >= 0 }
            .firstOrNull { line.take(it).count { char -> char == '"' } % 2 == 0 }
        marker?.let { line.take(it) } ?: line
    }
