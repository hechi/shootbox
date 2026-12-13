// SPDX-License-Identifier: AGPL-3.0-only
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.detekt)
    alias(libs.plugins.ktlint)
    application
}

group = "app.shootbox"
version = "0.1.0"

repositories {
    mavenCentral()
}

kotlin {
    jvmToolchain(21)
}

application {
    mainClass.set("app.shootbox.MainKt")
    // Memory budget: app + DB under 512 MB.
    applicationDefaultJvmArgs = listOf("-Xms64m", "-Xmx256m", "-XX:+UseSerialGC", "-XX:MaxMetaspaceSize=128m")
}

dependencies {
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.ktor.serialization.json)
    implementation(libs.logback)
    implementation(libs.exposed.core)
    implementation(libs.exposed.jdbc)
    implementation(libs.flyway.core)
    implementation(libs.flyway.mysql)
    implementation(libs.flyway.postgresql)
    implementation(libs.hikari)
    implementation(libs.bouncycastle)
    implementation(libs.angus.mail)
    runtimeOnly(libs.sqlite.jdbc)
    runtimeOnly(libs.mariadb.jdbc)
    runtimeOnly(libs.postgres.jdbc)

    testImplementation(kotlin("test-junit5"))
    testImplementation("org.junit.jupiter:junit-jupiter-params:5.10.1")
    testImplementation(libs.kotest.assertions)
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.json.schema.validator)
    testImplementation(libs.jackson.yaml)
    testImplementation(libs.greenmail)
    testImplementation(libs.testcontainers.mariadb)
    testImplementation(libs.testcontainers.postgresql)
}

tasks.test {
    useJUnitPlatform()
    // API contract tests read the spec from the repository.
    systemProperty(
        "openapi.path",
        rootProject.projectDir.parentFile
            .resolve("api/openapi.yaml")
            .absolutePath,
    )
    systemProperty("project.root", rootProject.projectDir.absolutePath)
    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = false
    }
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(file("config/detekt.yml"))
}
