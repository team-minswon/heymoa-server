# AsyncAPI Contract Test Guide

이 디렉터리는 저장소 루트 `asyncapi.yml`과 실제 WebSocket presentation DTO의 직렬화 계약을 함께 검증한다. 루트 `CLAUDE.md`와 `.claude/rules/`, 그리고 `api/src/test/kotlin/com/heymoa/support/docs/AGENTS.md`(REST 문서화)를 먼저 적용한다. 이 시험은 realtime 모듈 테스트(`:realtime:test`)에 있고 서버 전체 컨텍스트를 올리지 않는다.

## 계약의 기준

- 브라우저와 서버 사이의 공개 계약은 루트 `asyncapi.yml`이 기준이다.
- 공급자 내부 protocol은 AsyncAPI에 복제하지 않고 해당 infra adapter contract test에서 검증한다.
- WebSocket message를 변경할 때 DTO, emitter/handler 동작, `asyncapi.yml`, `XxxWebSocketDocsTest`를 한 변경으로 맞춘다.
- 실제 DTO를 `ObjectMapper`로 직렬화한 JSON을 schema에 대조한다. 손으로 만든 JSON example만 통과시키지 않는다.

## Message 작성 규칙

- 브라우저 command는 `{Action}Command`, 서버 event는 `{State}Event`, binary frame은 의미가 드러나는 이름을 사용한다.
- JSON object는 `additionalProperties: false`로 닫고 event별 필수 field를 `required`에 정확히 지정한다.
- 생략 가능한 field와 명시적 `null`을 구분한다. event에 해당하지 않는 조건부 field는 직렬화에서 생략하며 불필요하게 nullable property로 열지 않는다.
- enum, TSID pattern/길이, 문자열 및 숫자 범위와 고정 example을 실제 Kotlin validation 및 타입과 맞춘다.
- TSID는 13자리 Crockford Base32 문자열이며 숫자로 직렬화하지 않는다.
- binary 오디오는 PCM16, 16 kHz, mono, little-endian이고 non-empty, 짝수 byte, **최대 32,000 byte(1초분)** 제약을 모두 설명하고 테스트한다. 이 상한은 `asyncapi.yml`의 `maxLength`가 원본이다. STOMP 전송 계층 상한(`max-binary-message-size`)은 이보다 크고 별개다 — 둘을 섞지 않는다.

## 흐름과 오류

- partial이 delta인지 누적 snapshot인지, final 저장과 전송의 선후관계, sequence 순서를 명시한다.
- ready/connect/drain/forced-commit timeout을 configuration과 같은 값으로 기록한다.
- 인증 cookie와 Origin 검증을 server/channel 설명에 포함한다.
- 정상 완료, client protocol 오류, upstream/internal 오류의 terminal event와 close code를 각각 명시한다.
- 공개 오류 code는 안정적인 대문자 enum으로 유지하고 공급자 원문 오류나 secret을 노출하지 않는다.

## 검증 절차

1. 변경할 실제 DTO와 WebSocket handler/emitter를 먼저 확인한다.
2. 실패하는 `XxxWebSocketDocsTest`로 새 계약 또는 불일치를 드러낸다.
3. `asyncapi.yml`과 구현을 함께 최소 변경한다.
4. `./gradlew :realtime:test --tests '*WebSocketDocsTest'`를 실행한다. `asyncapi.yml`만 고쳐도 `:realtime:test` 가 다시 돈다(입력으로 선언돼 있다).
5. `npx --yes @asyncapi/cli validate asyncapi.yml`로 문서 구조를 검증한다.
6. `./gradlew spotlessCheck build`로 회귀를 확인한다. (레포 표준 명령)

**새 message를 선언하면 `AsyncApiMessageCoverageTest`가 DocsTest 등장을 요구한다.** payload가 없는
브라우저 → 서버 command라면 그 테스트의 `payloadlessCommands`에 추가하고, 채널 주소를
`assertChannelAddress`로 검증한다. binary message는 `assertBinaryFrame`이 계약의
`minLength`/`maxLength`를 직접 읽으므로 테스트에 숫자를 적지 않는다.

## 금지 사항

- OpenAI 등 upstream 전체 protocol을 우리 공개 AsyncAPI로 복제하지 않는다.
- 실제로 보내지 않는 message, field, 오류를 미래 확장용으로 미리 추가하지 않는다.
- 동적 식별자, 현재 시각, 무작위 값을 example로 쓰지 않는다.
- `asyncapi.yml`에서만 계약을 바꾸고 실제 직렬화 검증을 생략하지 않는다.
- 생성 산출물이나 CLI cache를 Git에 추가하지 않는다.
