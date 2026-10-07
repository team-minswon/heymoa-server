// 둘 이상의 모듈이 쓰는 외부 어댑터(S3·SQS·SES·ai). 공용 계층만 의존하고, 이 모듈을 의존하는 것은 조립 모듈뿐이다.
plugins {
    id("heymoa.kotlin-conventions")
}

dependencies {
    implementation(project(":core"))
}
