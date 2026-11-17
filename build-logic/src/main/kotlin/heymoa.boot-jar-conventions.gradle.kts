// 출력 build/libs/<프로젝트 이름>-<version>.jar 경로를 deploy/app/Dockerfile 과 CI(ci.yml)가 읽으니 바꾸지 않는다.
plugins {
    id("heymoa.kotlin-conventions")
    id("org.springframework.boot")
}
