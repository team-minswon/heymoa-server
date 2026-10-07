// 실행 jar 를 만드는 조립 모듈(루트)만 붙인다. 출력은 Boot 플러그인의 기본값 그대로
// `build/libs/<프로젝트 이름>-<version>.jar` 이고, `deploy/app/Dockerfile` 과 CI(`ci.yml`)가 이 경로를 읽는다.
plugins {
    id("heymoa.kotlin-conventions")
    id("org.springframework.boot")
}
