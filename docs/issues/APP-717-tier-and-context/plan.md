# APP-717 테스트 층과 컨텍스트 정리 — 계획

## 목표

- Spring 테스트 컨텍스트 수와 본문 밖 고정비를 줄인다. 병렬 실행이 아니라 캐시 키를 합친다.
- 통합 검사가 보던 것 중 DB·트랜잭션·직렬화·보안·제약과 무관한 규칙은 단위로 내린다. 경계는 통합에 남긴다.
- 프로덕션 코드는 동작을 바꾸지 않는 테스트 용이성 리팩터링만 한다.

## 순서

1. **기준 측정.** `build/test-results` XML 에서 Σclass − Σcase 를 고정비로, `Started … in` 줄을 컨텍스트 수로 잰다. 다른 세션과 같은 기계를 쓰므로 before/after 를 번갈아 두 번씩 잰다.
2. **키를 가르는 원인 전수.** `@WebMvcTest(controllers)`·`@MockkBean`·`@Import`·`@TestPropertySource`·`webEnvironment`.
3. **WebMvc 슬라이스를 한 벌로.** 목과 추가 빈을 `AbstractWebTest` 로 모으고 검사는 `@Autowired` 로 받는다. 목과 진짜 빈이 부딪히는 자리(`MeetingAnalysisCallbackReader`)는 spy 로 푼다. 문서 검사가 없는 컨트롤러는 슬라이스에서 뺀다. `clean openapi3` 결과가 전후로 같아야 한다.
4. **SpringBootTest 두 벌을 한 벌로.** `AbstractApiTest` 가 `AbstractIntegrationTest` 를 상속한다.
5. **단위로 내리기.** 조사 에이전트가 올린 후보 중에서 안전하고 효과가 큰 것부터 내린다. 새 단위 검사는 변이 하나로 빨간 것을 확인한다.
6. **규칙 문서.** `harness/rules/testing.md` 와 `support/docs/AGENTS.md` 에 같은 규약을 적는다.
7. **codex 적대 리뷰 1회.** 사실인 지적은 반영하고, 기각하면 이유를 한 줄로 남긴다.

## 하지 않는 것

- 구조가 큰 추출(분석 흐름 판정, 분석 run 검증, 노트 문맥 렌더링)은 하지 않고 PR 에 개선안으로만 남긴다.
- `PublishTranscriptAnalysisRunServiceIT` 의 `@TestPropertySource` 는 프로덕션 이음매를 바꿔야 해서 남긴다.
