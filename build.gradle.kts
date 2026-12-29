val awsSdkVersion = "2.61.7"
val mockitoKotlinVersion = "6.4.0"
val shedLockVersion = "6.6.1"

plugins {
    kotlin("jvm") version "2.3.21"
    kotlin("plugin.spring") version "2.3.21"
    kotlin("plugin.jpa") version "2.3.21"
    id("org.springframework.boot") version "4.2.1"
    id("io.spring.dependency-management") version "1.1.7"
    id("org.jlleitschuh.gradle.ktlint") version "15.0.1"
    jacoco
}

group = "com.devspace"
version = "0.0.1-SNAPSHOT"
description = "fair-share-api"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

// Merges the coverage of the two parts of the tests in CI
val jacocoCli: Configuration by configurations.creating

dependencies {
    jacocoCli("org.jacoco:org.jacoco.cli:${jacoco.toolVersion}:nodeps") { isTransitive = false }

    // --- Spring Boot ---
    implementation("org.springframework.boot:spring-boot-starter")
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-mail")

    // --- API description and Swagger UI (served only in the dev profile) ---
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.3.1")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-cache")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")

    // --- Kotlin Integrations ---
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation("tools.jackson.module:jackson-module-kotlin")

    // --- Database ---
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    runtimeOnly("org.postgresql:postgresql")
    runtimeOnly("org.flywaydb:flyway-database-postgresql")

    // --- AWS ---
    implementation(platform("software.amazon.awssdk:bom:$awsSdkVersion"))
    implementation("software.amazon.awssdk:s3")
    implementation("software.amazon.awssdk:sesv2")

    // --- Caffeine ---
    implementation("com.github.ben-manes.caffeine:caffeine")
    implementation("com.bucket4j:bucket4j_jdk17-core:8.23.0")
    implementation("com.bucket4j:bucket4j_jdk17-postgresql:8.23.0")

    // --- ShedLock ---
    implementation("net.javacrumbs.shedlock:shedlock-spring:$shedLockVersion")
    implementation("net.javacrumbs.shedlock:shedlock-provider-jdbc-template:$shedLockVersion")

    // --- Testing ---
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
    testImplementation("org.mockito.kotlin:mockito-kotlin:$mockitoKotlinVersion")
    testImplementation("org.springframework.security:spring-security-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-localstack")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("net.javacrumbs.shedlock:shedlock-test-support:$shedLockVersion")
    testImplementation("com.icegreen:greenmail-junit5:2.1.18")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
    jvmToolchain(25)
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_25
        freeCompilerArgs.addAll(
            "-Xjsr305=strict",
            "-Xannotation-default-target=param-property",
        )
    }
}

allOpen {
    annotation("jakarta.persistence.Entity")
    annotation("jakarta.persistence.MappedSuperclass")
    annotation("jakarta.persistence.Embeddable")
}

tasks.withType<Test> {
    useJUnitPlatform()
    // Two JVMs, each with its own Postgres container and Spring contexts: about a quarter faster than one,
    // and a third isn't faster than two on GitHub's machines
    maxParallelForks = 2
    // Most code here runs only a few times, so compiling it quickly gains more than optimizing it
    jvmArgs("-XX:TieredStopAtLevel=1")
    // CI runs the parts on two machines. The second is whatever the first isn't, so no test is left out.
    val firstPart = listOf("**/expenses/**", "**/groups/**", "**/users/**")
    when (val part = providers.gradleProperty("testPart").orNull) {
        null -> {}
        "1" -> include(firstPart)
        "2" -> exclude(firstPart)
        else -> error("testPart is 1 or 2, not $part")
    }
    // ApiDocsIntegrationTest compares the API with this file, so a change to it must rerun the tests
    inputs.file("docs/api/openapi.json").withPathSensitivity(PathSensitivity.RELATIVE)
    // The tests of both realms and of the hosting read these
    inputs
        .files("docker/keycloak", "hosting/api.fly.toml", "hosting/keycloak.fly.toml", "keycloak-theme/production")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    finalizedBy(tasks.jacocoTestReport)
}

ktlint {
    version.set("1.8.0")
    debug.set(false)
    verbose.set(true)
    android.set(false)
    outputToConsole.set(true)
    ignoreFailures.set(false)
    enableExperimentalRules.set(false)
}

tasks
    .matching {
        it.name.contains("KtlintCheckOverKotlinScripts") || it.name.contains("KtlintFormatOverKotlinScripts")
    }.configureEach {
        enabled = false
    }

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

// For the CI job that merges the coverage, which has no Gradle
tasks.register<Copy>("copyJacocoCli") {
    from(jacocoCli)
    into(layout.buildDirectory.dir("jacoco-cli"))
    rename { "jacococli.jar" }
}
