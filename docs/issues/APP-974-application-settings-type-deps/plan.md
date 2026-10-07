# application 의 설정 타입 직접 의존 끊기 — 구현 기록

- 이슈: APP-974 (PRO-57-I18). 브랜치 `feat/app-974/application-settings-type-deps`
- 하는 일: application 이 import 하던 `<도메인>.infra` 의 `@ConfigurationProperties` 데이터 클래스 12개와 실행기·스케줄러 빈 이름 상수 3개를 `com.heymoa.shared/infra` 로 옮겼다. prefix·키·기본값·상수 이름은 그대로다.

## 변경 목록

| 무엇 | 어디로 |
|---|---|
| `AgentChatTurnWatchdogProperties` `InternalTranscriptSyncProperties` `AgentOAuthProperties` `AnalysisProperties` `DesktopAuthProperties` `DiarizationProperties` `IntegrationProperties` `ProjectKnowledgeTraversalProperties` `TranscriptAnalysisApplyProperties` `TranscriptAnalysisSnapshotProperties` `TranscriptionProperties` `InvitationRateLimitProperties` | `git mv` → `shared/infra/` (package·import 줄만 바뀜) |
| `ANALYSIS_DISPATCH_EXECUTOR` `OUTBOX_KICK_EXECUTOR` `SUMMARY_REDISPATCH_SCHEDULER` | 각 `*Config` 의 companion 에서 `shared/infra/ExecutorNames.kt` 의 최상위 `const val` 로. Config 클래스(로거·빈 정의)는 제자리 |
| `ToolProvider` | `integration/domain` → `shared/domain` (아래 판단 1) |
| `FlacEncoder.ENCODE_TIMEOUT` | `DiarizationProperties` companion 으로 (아래 판단 2) |
| `backward-imports.txt` | `DeleteNoteService.kt … diarization.infra.DiarizationProperties` 한 줄 삭제(해소). 새 줄 없음 |
| `harness/rules/architecture.md`, `AGENTS.md` | `shared/infra` 구조 줄(`(후속)` 제거)과 「대기·간격·시한」 절에 Properties 자리 명시 |

## 판단

1. **`ToolProvider` 를 `shared/domain` 으로.** `IntegrationProperties.providers: Map<ToolProvider, …>` 가 `integration.domain` 을 import 하는데 `shared` 는 도메인을 import 할 수 없다(`BoundaryRuleTest` 가 후방 import 로 센다). 열거형이고 영속은 이름 문자열이라 이동이 안전하다. 다른 방법은 `IntegrationProperties` 를 옮기지 않는 것인데 완료 기준과 어긋난다.
2. **`ENCODE_TIMEOUT` 이동.** `DiarizationProperties.init` 이 `FlacEncoder.ENCODE_TIMEOUT` 을 읽어 `shared → diarization.infra` 후방 import 가 된다. 상수를 `DiarizationProperties.ENCODE_TIMEOUT` 으로 옮기고 `FlacEncoder` 가 그것을 쓴다(값 10분 불변). 로거를 선언한 `FlacEncoder` 클래스는 옮기지 않았다.
3. **완료 기준 rg 의 해석.** 이슈의 첫 `rg` 는 `shared.infra.*Properties` 도 `[a-z]+.infra` 로 잡는다. 그래서 `(?!common)` 를 `(?!common|shared)` 로 넓혀 돌렸고 결과가 없다. `shared` 는 목적지이므로 이 해석이 이슈 의도다(설계와 달라진 것으로 이슈 댓글에 적을 것).
4. `@ConfigurationPropertiesScan` 은 `com.heymoa` 루트라 그대로 찾는다. 기동 통합 테스트 전체가 통과했고, `ContextInventoryIT` 인벤토리에 12개 Properties 빈이 새 패키지 이름으로 떠 있다.
5. 로거를 선언한 클래스(`OutboxKickExecutorConfig` 등)는 옮기지 않았다.

## 증거

- `rg -P -l '^import com[.]heymoa[.](?!common|shared)[a-z]+[.]infra[.][A-Za-z0-9_.]*(Properties|EXECUTOR|SCHEDULER)' src/main/kotlin/com/heymoa/*/application` → 결과 없음.
- `rg -o --no-filename -N '@ConfigurationProperties[(][^)]*[)]' src/main/kotlin | sort` 17줄이 이동 전후 동일(`diff` 무출력).
- `./gradlew spotlessCheck build` 통과.
- 기준선 대조: 테스트 목록은 기준에서 사라진 것 0, 늘어난 것 51건(기준 이후 병합된 APP-964·966·969·971·984·988·993 의 새 테스트, 이 이슈의 추가 없음). 리스너 목록 차이는 `@Order` 두 줄(APP-966 이후), 인벤토리 차이는 Properties 빈 이름의 패키지와 앞선 이슈의 빈 둘이다. 계약 해시는 기준(`2f7b0792…`·`56b8892c…`)과 같다(`contract.sh compare` 차이 없음).

## 충돌 가능 파일과 남은 위험

- import 블록이 겹칠 수 있는 파일: 위 application 서비스들과 `Fixtures.kt`·`AbstractWebTest.kt`. `architecture.md` 의 `shared` 구조 줄은 형제 이슈가 같이 고칠 수 있다.
- `realtime-owned.txt` 는 바꾸지 않았다(단순 파일 이름 키라 패키지 이동에 영향 없음).
- 같은 패키지에서 import 없이 쓰던 파일(`DiarizationAssemblyConfig` 등)에 import 를 더했다. 컴파일로 확인했다.
