# 공용 계층 이동 2 — note · proposal · diarization · transcription — 구현 기록

- 이슈: APP-958 (PRO-57-I25)
- 선례: APP-951·APP-973 `plan.md` — 같은 방식(`git mv`, 패키지·내용 불변, 컴파일 결과로 확정)

## 규모 — 한 커밋 (250 이하)

`domain`·`application` 의 `.kt` 에서 `realtime-owned.txt`(APP-993 판정, 파일 단순 이름)와 이미 core 인 것을 뺀 값을 이동 전에 센 값이다.

| 도메인 | 이동 |
|---|---|
| note | 49 |
| transcription | 16 (나머지는 이미 core 이거나 realtime 소속) |
| diarization | 50 |
| proposal | 91 |
| 합계 | 206 (전부 순수 rename) |

realtime 소속 파일은 건드리지 않았다(APP-1001 이 옮기는 중). 이동한 파일 어느 것도 realtime 소속 파일을 import 하지 않아 컴파일이 한 번에 통과했다. 층 순서(note → transcription → diarization → proposal)를 나눌 필요가 없어 한 묶음으로 끝냈다.

## 바뀐 것

- 이동 206개: `git mv src/main/kotlin/com/heymoa/… core/src/main/kotlin/com/heymoa/…`, 패키지·내용 불변.
- `core/build.gradle.kts`: `jackson-module-kotlin`(`AppendRelationEventsService` 의 `readValue`)과 `resilience4j-spring-boot4`(`AssemblyFailure`·`RecoverStaleDiarizationJobsService` 의 `CallNotPermittedException`) 직접 선언. 조립 모듈이 같은 버전으로 이미 선언하던 것이라 새 의존성이 아니다.
- `harness/rules/architecture.md`·`AGENTS.md` 모듈 절.

## 판단

- **조립에 남긴 파일: 없음.** `infra` 패키지를 import 하는 파일이 없어 `core-infra-imports.txt` 규칙에 새로 걸린 줄이 없다(`AuditableEntity` 한 줄 그대로). 외부 SDK 가 아닌 라이브러리(resilience4j 예외 타입)는 포트로 풀지 않고 의존 선언으로 처리했다.
- **회의 생애주기 경계**: note · transcription 이 모두 core 에 있어 `BoundaryRuleTest` 의 `UNITS` 는 같은 위치(core)에서 그대로 통과한다. 허용 목록 삭제·추가 0줄.
- **로거를 선언한 클래스**는 패키지·이름이 같아 `scope_name` 불변.

## 증거

| 기준 | 결과 |
|---|---|
| `./gradlew :core:build` 단독 | 통과(kover 포함) |
| 전체 `spotlessCheck build` | 통과 (3m 53s) |
| rename 만 | `git diff -M --numstat` 에서 내용이 바뀐 파일: `core/build.gradle.kts`·`AGENTS.md`·`architecture.md` 뿐. rename 206 |
| 계약 해시 | 이동 전 ↔ 후 동일: `openapi3.yml 2f7b0792…a7f276`, `asyncapi.yml 56b8892c…b0a53` |
| 리스너 | 66줄 동일 |
| 인벤토리 | 바이트 동일 |
| 테스트 목록 | 3028건 → 동일(감소·개명 0). 이동 직전 커밋을 같은 방법으로 돌린 값과 맞댐 |
| Docker | `docker build -f deploy/app/Dockerfile .` 통과 |

## 설계와 달라진 것

없습니다. 이슈의 「infra 를 부르는 application 은 조립에 남김」 대상이 이번 도메인에는 없었다.

## 남은 위험 · 충돌 가능 파일

- APP-1001(realtime 이전)과 `harness/rules/architecture.md` 모듈 절, `AGENTS.md` 경로 표, `core/build.gradle.kts`, `realtime-owned.txt` 가 겹칠 수 있다.
- 병행 브랜치가 이동 대상의 내용을 수정하면 rename 감지로 대개 자동 병합된다. 새 경로는 `core/src/main/kotlin/…`.
