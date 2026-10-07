# api 이전 2 — SSE · 나머지 컨트롤러 · 조립 모듈 정리 — 구현 기록

- 이슈: APP-1003 (PRO-57-I33). 선례: APP-1002(컨트롤러 이동), APP-1001(`compile-block.sh`), APP-998
- 기준 커밋: 프로젝트 브랜치 `47d37faf`(APP-987 병합 뒤)

## 바뀐 것

| 변경 | 내용 |
|---|---|
| 이동 64개 | 조립 모듈의 `presentation/api`(채팅 SSE `AgentChatTurnEventsController`·스트림 펌프 `AgentChatStreamPump`·채팅 컨트롤러, agentcontext·diarization·integration·notification·project·user·전사 REST 컨트롤러와 DTO) 63개와 `workspace/application/InvitationEmailConsumer.kt` 를 `git mv` 로 `api/src/main/kotlin/<같은 경로>` 에. 패키지·내용 불변(rename). 250개 미만이라 한 커밋 |
| 조립 모듈 | `src/main/kotlin` 에 `Application`·`ClockConfig`·`SchedulingConfig` 만 남았다 |
| 루트 `build.gradle.kts` | `implementation(project(":api"))` → `runtimeOnly(project(":api"))` + `testImplementation(project(":api"))`. 조립 main 이 api 를 import 하지 않아 그대로 컴파일된다(APP-1001 의 realtime 과 같은 방식) |
| `InvitationEmailConsumer` | SES(`AwsServiceException`) 를 직접 잡아 core 로 못 간다(APP-951). SES 어댑터와 큐 소비자는 api 소속(APP-990·998)이라 api 로 옮겼다. 경로는 `workspace/application` 그대로 — 규칙 테스트(`ModuleBoundaryRuleTest`·`PackageLayoutTest`·`BoundaryRuleTest`·`CommonOwnership`) 가 모두 통과해 경로 때문에 막히지 않았다 |
| 문서 | `harness/rules/architecture.md` 모듈 절·표, `AGENTS.md` 경로 표 |
| 이 폴더 | `compile-block.sh` — api↔realtime 양방향 + 조립 main → api·realtime |

리소스(`templates/email/invitation.html`·`ValidationMessages.properties`)는 조립 모듈 `src/main/resources` 에 그대로 둔다(클래스패스에서 같이 보이고, 이동은 이슈 범위 밖).

## 증거

| 기준 | 결과 |
|---|---|
| 최종 컴파일 차단(Q5) | `compile-block.sh`: `차단 확인: api → realtime (Importer.kt Unresolved reference 'RealtimeOnly')`, `realtime → api ('ApiOnly')`, `. → api`, `. → realtime`, `되돌린 뒤 통과` |
| 모듈 의존 | `api`·`realtime` build.gradle.kts 는 `project(":core")` 만 선언(infra·persistence·서로 없음) |
| 전체 `clean spotlessCheck build` | BUILD SUCCESSFUL 3m 30s |
| 계약 해시 | `contract.sh build` → `compare baseline/contract.sha256`: `계약 산출물: 차이 없음` (openapi3.yml `2f7b0792…`, asyncapi.yml `56b8892c…`) |
| 테스트 목록 | 기준 대비 사라진 이름 0(클래스 단순명+케이스명), 실패·건너뜀 0. 늘어난 것은 형제 이슈의 새 테스트 |
| 리스너·인벤토리 | 차이는 형제 이슈의 것뿐(`TranscriptionProperties` 등 `shared.infra` 이름, 초대 알림 리스너, `@Order` 표기). 이 이슈가 옮긴 컨트롤러·펌프·소비자 줄은 변화 없음 |

## 허용 목록 변화

없음(삭제·추가 0).

## 안 한 것 · 남은 위험

- jar·docker·단일 jar 기동은 build 의 bootJar 까지만 확인(컨테이너 기동 시험은 오케스트레이터 몫).
- 충돌 가능 파일: `harness/rules/architecture.md` 모듈 절, `AGENTS.md` 경로 표, 루트 `build.gradle.kts`.
