# 명령 기록 — APP-956

저장소 루트는 `.worktrees/app-956`, 비교용 `dev` 는 `.worktrees/app-956-base`(`git worktree add --detach … origin/dev`, 끝나면 `git worktree remove`). 모든 `./gradlew` 는 `JAVA_HOME=…/corretto-25.0.3/Contents/Home`, `--no-daemon --console=plain`. 이 환경의 셸에는 `rg` 가 없어 문서 대조는 파이썬 스크립트로 했다.

## 1. 문서 ↔ 구조 대조 (완료 기준 1·2)

```bash
docs/issues/APP-956-final-rules-and-operations-check/doc-paths.py > evidence/doc-paths.out   # 종료 코드 0
```

`doc-paths.py` 가 하는 일:

1. `settings.gradle.kts` 의 `include(...)` 에서 모듈 이름을 뽑아, 각 모듈에 대해 `<모듈>/build.gradle.kts`·`<모듈>/src` 가 있고 `AGENTS.md` 에 `` `<모듈>/` `` 가, `harness/rules/architecture.md` 에 `` `<모듈>` `` 가 적혔는지 본다 → core·persistence·infra·api·realtime 다섯 모두 폴더 있음·두 문서에 적힘
2. `git ls-files` 에서 `build.gradle.kts` 를 가진 최상위 폴더 중 `include` 에 없는 것을 찾는다 → `build-logic` 하나(`includeBuild`, 모듈 아님)
3. `AGENTS.md`·`CLAUDE.md`·`harness/README.md`·`harness/rules/*.md`·`harness/skills/*/SKILL.md`·두 `support/docs/AGENTS.md` 의 백틱 경로·마크다운 링크 191건이 실제로 존재하는지 본다(`…` 줄임은 앞 구간+끝 이름, `shared/domain` 같은 패키지 상대 표기는 추적 파일 경로의 한 구간, 클래스 이름은 `.kt` 를 뗀 것). 없는 것 0건. 빌드 생성물(`build/…`)·docs 레포·브랜치/워크트리 이름은 외부로 분류해 출력에 이유와 함께 남겼다

보조로 손으로 한 확인: 모듈별 추적 소스 세트를 `git ls-files <모듈> | cut -d/ -f2-3 | sort -u` 로 열거해 `AGENTS.md` 의 「core/ · persistence/ …(필요하면 src/test/·src/testFixtures/)」 표와 맞췄다 — core(main·test·testFixtures), persistence(main·testFixtures), infra(main), api(main·test·testFixtures), realtime(main·test·testFixtures), 루트(main/kotlin·main/resources·test/kotlin·test/resources). `harness/rules/` 9개 파일이 모두 `AGENTS.md` 의 rule 표에 있다. 마이그레이션: `persistence/src/main/resources/db/migration/` 81개, 옛 위치 `src/main/resources/db/migration` 은 없다.

**한계**: 3번은 정규식으로 백틱 안의 `/` 를 가진 토큰을 잡는다. 따옴표 없이 쓴 경로나 문장 속 서술(예: 「루트 `src/test/` 에 남는 것」)이 현실과 맞는지는 이 스크립트가 못 본다 — 그 부분은 아래 「고친 문서」처럼 사람이 읽고 대조했다.

## 2. 기준선 대조 (완료 기준 6, Q1·Q2·Q8·Q14)

```bash
rm -rf build/kspCaches */build/kspCaches
./gradlew --no-daemon --console=plain clean spotlessCheck build          # 세 번 모두 BUILD SUCCESSFUL (3m46s, 3m50s, 커밋 뒤 3m59s)
D=docs/issues/APP-944-baseline-test-contract-listener-timing
$D/test-results.sh gen <출력>                                            # 3072건, 실패 0 (세 빌드의 목록이 cmp 로 동일)
$D/test-results.sh compare <첫 빌드 목록>                                # 차이 없음 (3062건)
$D/test-results.sh compare                                              # dev 기준(2924건) 대비: 사라진 19줄=클래스만 옮겨진 같은 이름, 늘어난 167줄
$D/listeners.sh compare                                                 # 차이 있음(Q2 에서 설명)
ROOT=<dev 워크트리> SRC=<dev 워크트리>/src/main/kotlin $D/listeners.sh gen > dev-listeners.txt   # dev 쪽 실측(63줄, baseline/listeners.txt 와 동일)
$D/inventory.sh compare                                                 # 종료 코드 1, 차이는 Q14 에서 설명
$D/contract.sh build <dev 워크트리> <dev.sha256>
$D/contract.sh build . <branch.sha256>
$D/contract.sh compare <dev.sha256> <branch.sha256>                     # 계약 산출물: 차이 없음, 0
```

테스트 목록 대조는 계약·인벤토리의 `clean` 보다 먼저 했다(`clean` 이 결과 XML 을 지운다). `listeners.sh` 는 `SRC` 를 주지 않으면 하위 모듈이 없는 옛 트리에서 빈 목록을 냈다(`ls -d` 가 실패한 채 파이프가 이어짐) — 그래서 `dev` 쪽은 `SRC` 를 명시했다.

## 3. 컴파일 차단·규칙 위반 (Q5·Q6)

```bash
docs/issues/APP-1003-api-sse-remaining-assembly-cleanup/compile-block.sh        # evidence/compile-block.log
docs/issues/APP-956-final-rules-and-operations-check/rule-violation.sh          # evidence/rule-violation.log (새 스크립트)
./gradlew -q :api:dependencies --configuration compileClasspath | grep 'project :'      # :core
./gradlew -q :realtime:dependencies --configuration compileClasspath | grep 'project :' # :core
./gradlew -q :dependencies --configuration compileClasspath | grep 'project :'          # :core :infra :persistence
./gradlew -q :dependencies --configuration runtimeClasspath | grep 'project :'          # + :api :realtime
```

`rule-violation.sh` 는 위반 파일을 `trap` 으로 지운다. 실행 뒤 `git status --short` 에 위반 파일이 없음을 확인했다. realtime→조립 모듈 import 한 건은 손으로 만들고 지웠다(`evidence/realtime-to-root-compile.log`).

## 4. 빌드 설정 (Q7)

```bash
./gradlew -q help --init-script docs/issues/APP-956-final-rules-and-operations-check/q7.init.gradle | grep '^Q7'   # dev 워크트리와 이 브랜치에서 각각
diff <(sed 's/^Q7 //' evidence/q7-base.txt) <(grep '^Q7 :' evidence/q7-now.txt | sed 's/^Q7 //')
```

## 5. 롤백 리허설 (Q9)

```bash
cd <dev 워크트리> && ./gradlew --no-daemon bootJar && docker build --target prebuilt -f deploy/app/Dockerfile -t heymoa-server:app956-before .
cd <이 워크트리>  && docker build -f deploy/app/Dockerfile -t heymoa-server:app956-after .
docs/issues/APP-956-final-rules-and-operations-check/rehearse.sh up      # PostgreSQL 18.4 + Valkey 9.1
docs/issues/APP-956-final-rules-and-operations-check/rehearse.sh run     # before → after → before → after
docs/issues/APP-956-final-rules-and-operations-check/rehearse.sh down
```

## 6. `.github`·`deploy` (완료 기준 5)

```bash
git diff c0c98a8a..HEAD --stat -- .github deploy .dockerignore
git diff c0c98a8a..HEAD -- .github deploy
diff <(git show c0c98a8a:deploy/app/Dockerfile | grep -E '^(FROM|RUN|COPY|ADD|ENTRYPOINT|ENV|ARG)') <(git show HEAD:deploy/app/Dockerfile | grep -E '^(FROM|RUN|COPY|ADD|ENTRYPOINT|ENV|ARG)')
```

## 7. rebase (완료 기준 6)

```bash
git fetch origin
git merge-base origin/dev HEAD            # c0c98a8a… (= origin/dev)
git log --oneline HEAD..origin/dev | wc -l   # 0
git log --oneline origin/dev..HEAD | wc -l   # 61
git diff -M --summary origin/dev..HEAD -- '*.sql'   # 81개 모두 rename (100%)
git merge-tree --write-tree origin/dev HEAD         # 충돌 없음
ls src/main/resources/db/migration                  # No such file or directory
```

## 고친 문서

`harness/rules/testing.md` 의 「조립 모듈(루트) `src/test/` 에 남는 것」 두 줄이 이동이 끝난 지금과 맞지 않았다 — 「계약 파일을 읽는 테스트는 api·realtime 이동 때 옮깁니다」(이미 옮겨졌다: `*DocsTest`·`ExposedEnumContractTest`·`support/docs` 는 `api`, `AsyncApi*`·`*WebSocketDocsTest` 는 `realtime`)와 「대상이 api·realtime·infra에 있는 단위 테스트 — 그 모듈의 이동 이슈가 옮깁니다」(그런 이슈가 없었고, 루트 `src/test` 에는 대상이 `api` 에 있는 단위 테스트가 약 28개, `realtime` 에 1개(`NoteTopicEventListenerTest`)가 지금도 남아 있다 — 예: `AgentChatStreamPumpTest`·`MdcRequestFilterTest`. `infra` 대상은 없다. 개수는 클래스 이름으로 소스 모듈을 찾은 근사값이다). 현재 사실로 고쳤다. 나머지 문서(`AGENTS.md`·`architecture.md`·`modules.md`·`data-migration.md` 등)는 대조에서 어긋남이 없어 그대로 뒀다.
