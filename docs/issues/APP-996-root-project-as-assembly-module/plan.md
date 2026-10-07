# 루트 프로젝트를 조립 모듈로 고정 — Docker 복사 일반화 · 롤백 리허설 — 구현 기록

- 이슈: APP-996 (PRO-57-I21)
- 정본: docs `projects/PRO-57-하나의-boot-안에서-ws와-api-경계-분리/docs/issues/PRO-57-I21-root-project-as-assembly-module.md`, 구조는 같은 폴더 위 `docs/architecture.md`, 롤백 리허설은 `docs/qa.md` Q9
- 기준 커밋(이전): `e3941d31`(프로젝트 브랜치 팁, APP-964). 소스(`src/`)·테스트·리소스는 건드리지 않았다

## 바뀐 것

| 파일 | 변경 |
|---|---|
| `deploy/app/Dockerfile` | builder 의 소스 복사 다섯 줄(`gradlew`·`gradle`·`build-logic`·루트 파일 셋·`src`)을 `COPY . .` 하나로. 단계 구성·베이스 이미지·jar 이름·위치·`prebuilt`/`runtime` 타깃은 그대로 |
| `.dockerignore` | `build` → `**/build`, `.gradle`·`.kotlin` → `**/…`, `.worktrees` 추가. 모듈 폴더가 늘어도 그 안의 산출물이 컨텍스트에 안 섞인다. `build-logic/build…` 세 줄은 `**` 가 덮어 지웠다. `docs`·`.git`·`.env*` 제외와 `prebuilt` 용 `!build/libs/…jar` 예외는 그대로 |
| `settings.gradle.kts` | 루트=조립 모듈, 모듈은 루트 아래 하위 폴더로 `include`, 루트 `dependencies {}` 가 모두를 의존, Dockerfile 은 안 고친다는 규칙을 주석으로 |
| `harness/rules/architecture.md` | 「루트 프로젝트가 조립 모듈입니다」 절. 같은 규칙과 `COPY . .` 로 되돌리지 말 것 |

**왜 `COPY . .` 인가.** 모듈 폴더는 앞으로 이름이 계속 늘어난다. `COPY` 는 폴더 여럿을 구조를 지키며 한 줄로 받는 문법이 없어, 줄마다 적는 형태는 모듈 하나마다 다시 고쳐야 한다. 대신 무엇이 안 들어오는지를 `.dockerignore` 가 정한다. 이 한 줄이 APP-953 이 따로 더한 `build-logic`·`gradle.properties` 복사(빠지면 설정 단계 실패·Kotlin 데몬 OOM)를 같이 덮으므로 그 주석은 이 줄 위로 합쳤다. 대가: 컨텍스트의 어떤 파일이 바뀌어도 builder 의 이 레이어 이후가 다시 돈다(전에는 `deploy/` 등이 바뀌어도 캐시가 살았다). 소스가 바뀌면 어차피 같은 레이어가 갱신되므로 실익은 `deploy/`·문서만 바꾸는 커밋의 빌드 시간뿐이고 잰 값은 없다. 또 builder 에 `asyncapi.yml`·`deploy/`·`harness/` 도 복사된다(`bootJar` 는 읽지 않는다).

## 완료 기준별 증거

| # | 기준 | 증거 |
|---|---|---|
| 1 | `bootJar` 뒤 `build/libs/` 에 기존 이름 jar, `java -jar` 로 `/actuator/health` UP | `./gradlew bootJar` → `build/libs/heymoa-server-0.0.1-SNAPSHOT.jar`(+`-plain.jar`, 이전부터 있음). `java -jar` 로 띄워 `{"status":"UP"}`, `ws-check.py` 통과(아래 환경). `--target prebuilt` 빌드도 통과해 `**/build` 아래 `!build/libs/…jar` 예외가 살아 있음을 확인(`/app/app.jar` 114351683 바이트) |
| 2 | 이동 전·후 `clean openapi3` 산출물·`asyncapi.yml` 무차이 | `contract.sh build` 를 `e3941d31` 별도 워크트리와 이 브랜치에서 각각 돌려 `compare` → `계약 산출물: 차이 없음`, 종료 0. 두 해시 `openapi3.yml 2f7b0792…a7f276`, `asyncapi.yml 56b8892c…b0a53`. APP-944 `baseline/contract.sha256` 과도 `차이 없음`, 종료 0 |
| 3 | `git diff --stat -M` 에 src 변경 없음 | 아래 「diff」. 변경은 `deploy/`·`.dockerignore`·`settings.gradle.kts`·규칙 문서·이 폴더. **`.dockerignore` 는 이슈 문장이 든 목록(`deploy`·`settings.gradle.kts`·규칙 문서)에 없지만 빌드 컨텍스트 정의라 같이 바뀌어야 한다** |
| 4 | `docker build -f deploy/app/Dockerfile .` 통과, 빈 모듈 폴더를 더해도 Dockerfile 을 안 고치고 통과 | 아래 「빈 모듈 폴더 시험」 |
| 5 | 이전·이후 이미지 교차 기동 기록 | 아래 「롤백 리허설」 |
| 6 | 기준선 대조 | 아래 「기준선 대조」 |

### diff

`git diff --stat -M origin/pro-57/하나의-boot-안에서-ws와-api-경계-분리...HEAD` 에 `src/` 경로가 없다(커밋 뒤 확인, 아래 「확인 명령」).

### 빈 모듈 폴더 시험

임시로 `modx/`(`build.gradle.kts` 에 `heymoa.kotlin-conventions` 한 줄, `src/main/kotlin/Dummy.kt` 한 개), `settings.gradle.kts` 에 `include("modx")`, 루트 `dependencies` 에 `implementation(project(":modx"))` 를 더하고, 컨텍스트에 섞이면 안 되는 `modx/build/junk/x`·`build-logic/build/junk/x` 를 만들었다. **Dockerfile 은 한 글자도 안 고쳤다**(시험 전·후 md5 `60e82765…` 동일).

- `docker build --progress=plain -f deploy/app/Dockerfile .` 통과. 로그에 `:modx:compileKotlin`·`:modx:jar`, 결과 jar 에 `BOOT-INF/lib/modx.jar`
- 컨텍스트 점검: `FROM scratch` + `COPY . /ctx` 만 있는 임시 Dockerfile 로 `-o` 추출해 `modx/` 에는 `build.gradle.kts`·`src/…/Dummy.kt` 둘뿐, `build`·`.gradle`·`.kotlin` 디렉터리 없음, `docs`·`.worktrees` 없음(그 시점 최상위: `build-logic`·`deploy`·`gradle`·`harness`·`modx`·`src` 와 루트 파일들)
- 되돌림: `modx/`·`build-logic/build/junk` 삭제, `settings.gradle.kts`·`build.gradle.kts` 복원, 임시 이미지 삭제. `git status` 가 의도한 변경만 남는다

처음 한 번은 `include`·루트 의존 없이 폴더만 더하고 빌드했는데 통과는 했으나 `modx` 가 컴파일 대상이 아니라 시험이 못 된다 — 그래서 위처럼 의존까지 건 것을 증거로 쓴다.

### 롤백 리허설

lab·AWS 에는 접근하지 않았다(운영·AWS 쓰기 금지). **로컬 Docker 에서 했다.**

이미지: `heymoa-server:app996-before` = `e3941d31` 에서 `docker build -f deploy/app/Dockerfile .`, `heymoa-server:app996-after` = 이 브랜치. 둘 다 기본 타깃(`runtime`). 두 이미지의 `/app/app.jar` 는 크기 114351683 바이트, 엔트리 2861개로 이름 목록이 같다(`unzip -Z1 | sort | cmp`).

의존(전부 컨테이너, 같은 도커 네트워크):

| 의존 | 어떻게 |
|---|---|
| PostgreSQL | `postgres:18.4`(`deploy/db/postgres/compose.local.yml` 와 같은 태그·계정) 컨테이너, `SPRING_DATASOURCE_URL=jdbc:postgresql://<컨테이너>:5432/heymoa` 로 덮음 (local 프로파일 기본 `localhost`) |
| Valkey | `valkey/valkey:9.1` 컨테이너, `REDIS_HOST=<컨테이너>` |
| SQS | **붙이지 않았다.** `AWS_SQS_LISTENER_ENABLED=false`(application.yml 이 「SQS 가 안 닿을 때의 탈출구」로 둔 스위치) + 더미 `AWS_ACCESS_KEY_ID`/`AWS_SECRET_ACCESS_KEY`. 처음엔 이것 없이 띄웠더니 `heymoa-outbound` 큐 속성 해석에서 `Unable to load credentials` 로 양쪽 이미지 모두 기동 실패했다(변수가 아니라 환경 문제). SQS 수신 경로는 이 점검에 안 들어간다 |
| OTel | `OTEL_SDK_DISABLED=true`(수집기가 없어 `localhost:4318` 오류만 쌓인다). 에이전트는 `ENTRYPOINT` 대로 붙고 계측만 끈다 |

점검(`ws-check.py <포트>`, 표준 라이브러리만): ① `/actuator/health` 가 UP ② `/ws/transcriptions` 핸드셰이크가 쿠키 없이 `401`, ③ local 프로파일의 access-token 비밀값으로 만든 HS256 JWT 를 `access_token` 쿠키로 보내면 `101`(Origin `http://localhost:3000`), ④ 이어 STOMP `CONNECT` 에 `CONNECTED` 응답. 로그 키 점검(Q9 의 「로그 키」)은 하지 않았다.

| 순서 | 이미지 | health | ws-check | 기동 시간 |
|---|---|---|---|---|
| 1 | before | UP | 401 / 101 / CONNECTED | 21.5s |
| 2 | after | UP | 401 / 101 / CONNECTED | 12.8s |
| 3 | before | UP | 401 / 101 / CONNECTED | 17.4s |
| 4 | after | UP | 401 / 101 / CONNECTED | 18.6s |

번갈아 띄웠고 같은 DB 를 그대로 썼다(2번에서 Flyway 가 이미 적용된 상태를 만나고, 3번이 이전 이미지가 이후 이미지가 건드린 DB 에서도 뜬다). 소스·마이그레이션이 같으므로 이 쌍으로는 스키마 되돌림이 시험되지 않는다 — 스키마가 달라지는 이슈의 몫이다. 기동 시간은 한 번씩 잰 값이라 비교 근거가 아니다.

**못 한 것.** lab·ECS 에서의 기동, 실제 태스크 정의의 `healthCheck`(`curl -fsS …/actuator/health`)를 거친 판정(이미지에 `curl` 이 있는지는 `runtime-base` 단계가 그대로라 바뀌지 않았다), SQS·S3·SES 경로, 로그 키 확인, 오디오 프레임을 실은 WebSocket 흐름(접속·CONNECTED 까지만), ARM 이미지(로컬 Docker 의 아키텍처 그대로 빌드했다).

### 기준선 대조

| 대조 | 결과 |
|---|---|
| 계약 해시 | 위 2 번: `차이 없음`, 종료 0 |
| 전체 `./gradlew cleanTest spotlessCheck build` | `BUILD SUCCESSFUL in 3m 26s`. 테스트 2941건, 실패 0 · 건너뜀 0 (`TranscriptionDrainSchedulerTest` 간헐 실패 없음) |

`test-results.sh`·`listeners.sh`·`inventory.sh` 대조는 `src/` 가 같고 빌드 설정은 건드리지 않았으므로 하지 않았다. 대조가 필요한 변경이 아니다(전체 `build` 의 테스트 건수만 아래에 적는다).

## 안 한 것

- 소스·테스트·리소스 이동, 패키지 변경, 모듈 선언(후속 이슈)
- CI(`.github/`)·Dockerfile 단계 구성 변경. `ci.yml` 에는 소스 복사 줄이 없고(`grep COPY` 0건) 마이그레이션 점검 경로(`src/main/resources/db/migration`)만 소스를 가리킨다 — 이슈대로 `I54` 몫이다. CI 의 `prebuilt` 경로는 로컬에서 `--target prebuilt` 로만 시험했다
- 컨텍스트가 커져 builder 캐시가 더 자주 깨지는 점의 실측

## 확인 명령

```bash
git diff --stat -M origin/pro-57/하나의-boot-안에서-ws와-api-경계-분리...HEAD
git diff --stat -M origin/pro-57/하나의-boot-안에서-ws와-api-경계-분리...HEAD | grep -c ' src/'   # 0
python3 docs/issues/APP-996-root-project-as-assembly-module/ws-check.py <포트>
```
