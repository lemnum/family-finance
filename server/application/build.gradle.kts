plugins {
    `java-library`
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

dependencies {
    // 用例层只需要 Spring 容器能力，不引 Web、不引数据库
    implementation(platform(libs.spring.boot.bom))
    implementation(libs.spring.boot.starter)
    // 事务边界在用例层：只引 spring-tx（声明式事务的注解与语义），不引 JDBC
    implementation(libs.spring.tx)

    // 跨端共享的领域内核（common:domain 的 jvm 变体，Java 直接消费）。
    // 用例层对外暴露的规则/值对象来自这里，故用 api 让其传递给 adaptor / infrastructure。
    api(project(":common:domain"))
    // 跨端 HTTP 契约与错误码目录（错误码→HTTP 映射、响应壳常量）
    implementation(project(":common:api"))
    // 跨端业务规则（账号校验、账本角色规则、金额输入口径）
    implementation(project(":common:business"))

    // JSON 序列化/解析（hash 规范内容、tag 快照、事件 before/after）
    implementation("tools.jackson.core:jackson-databind")

    testImplementation(libs.spring.boot.starter.test)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.withType<Test> {
    useJUnitPlatform()
}

// 编译期保留方法参数名：Spring MVC 的 @PathVariable / @RequestParam 在不写显式名字时，
// 靠的就是 class 文件里的 MethodParameters（否则报 "Name for argument of type [long] not specified"）。
tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.add("-parameters")
}
