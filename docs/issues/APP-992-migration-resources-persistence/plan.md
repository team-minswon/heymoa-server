# APP-992 (I54) 마이그레이션 리소스의 persistence 이전

## 변경
- `src/main/resources/db/migration/*` 81개를 `persistence/src/main/resources/db/migration/` 로 `git mv`(이름 변경만, 내용·파일 이름·버전 불변 — 체크섬).
- `.github/workflows/ci.yml` 「Check migration versions」의 `ls` 경로, `harness/rules/data-migration.md` 의 경로 문구(+ 옛 경로를 비워 둔다는 문장) 수정.
- `application.yml` 의 `spring.flyway.locations: classpath:db/migration` 은 그대로다 — 클래스패스 경로라 jar 가 달라도 같다.
- 옛 경로를 가정하는 코드·테스트·스크립트·Dockerfile·`.dockerignore` 는 없다(rg 전수). `docs/superpowers/plans/` 와 옛 `docs/issues/*/plan.md` 의 경로는 당시 기록이라 고치지 않는다. AGENTS.md 는 경로를 적지 않아 변경 없음.

## 병행 브랜치 충돌 범위
`git branch -r` 는 `origin/dev` 와 프로젝트 브랜치뿐이다(pro-54·pro-56 원격 브랜치 없음). 프로젝트 브랜치와 dev 의 마이그레이션 이력은 같다(최신 APP-887, #353). 지금은 충돌이 없다.
앞으로 옛 경로에 새 마이그레이션을 더하는 브랜치가 이 PR 뒤에 `dev` 로 들어오면, git 은 rename 을 따라가 새 경로로 옮기지 못하고 **옛 경로에 새 파일로 남긴다**(충돌 표시 없이). 그러면 `classpath:db/migration` 이 두 위치를 모두 읽어 오류 없이 도는데(버전이 다르면 둘 다 적용) 파일이 두 곳에 흩어진다. 같은 버전이면 기동이 죽는다.
- 병합 뒤 옛 경로(`src/main/resources/db/migration`)는 비어 있어야 한다. 병합 직전 `git ls-tree -r origin/dev -- src/main/resources/db/migration` 가 비었는지 확인하고, 남아 있으면 같은 PR 에서 `git mv` 로 합친다.
- CI 중복 점검은 새 경로만 본다. 옛 경로에 잘못 들어온 파일은 점검이 못 잡으므로 위 확인(그리고 data-migration.md 문장)이 그물이다.

## 증거
1. `git diff -M --stat`: 마이그레이션 81개 전부 rename, 내용 변경 0.
2. 통합 테스트(AbstractIntegrationTest)가 빈 DB 에 전부 적용 — 전체 build 통과(아래). `bootJar` 의 `BOOT-INF/lib/persistence.jar` 안에 `db/migration/V*` 81개, 루트 jar 에는 없음. `docker build -f deploy/app/Dockerfile .` 기본 타깃 성공.
3. CI 점검 명령: `V8__dup.sql` 을 일부러 더해 새 경로에서 `DUP=[8]` 로 잡힘을 확인, 삭제 후 빈 결과로 원복.

## 남은 위험
기동 헬스체크를 실제 컨테이너로 올려 보지는 않았다(통합 테스트의 Flyway 적용으로 대신). 충돌 가능 파일: ci.yml(해당 줄), data-migration.md(1~5행).
