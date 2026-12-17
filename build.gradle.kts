val awsSdkVersion = "2.41.31"
val testContainersVersion = "1.20.4"
val mockitoKotlinVersion = "6.2.3"
val jacksonBomVersion = "3.0.2"
val caffeineVersion = "3.2.3"
val shedLockVersion = "6.6.1"

plugins {
    kotlin("jvm") version "2.3.0"
    kotlin("plugin.spring") version "2.3.0"
    kotlin("plugin.jpa") version "2.3.0"
    id("org.springframework.boot") version "4.0.2"
    id("io.spring.dependency-management") version "1.1.7"
    id("org.jlleitschuh.gradle.ktlint") version "12.1.0"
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

dependencies {
    // --- Spring Boot ---
    implementation("org.springframework.boot:spring-boot-starter")
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-mail")
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-cache")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")

    // --- Kotlin Integrations ---
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation(platform("tools.jackson:jackson-bom:$jacksonBomVersion"))
    implementation("tools.jackson.module:jackson-module-kotlin")

    // --- Database ---
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    runtimeOnly("org.postgresql:postgresql")
    runtimeOnly("org.flywaydb:flyway-database-postgresql")

    // --- AWS ---
    implementation(platform("software.amazon.awssdk:bom:$awsSdkVersion"))
    implementation("software.amazon.awssdk:s3")

    // --- Caffeine ---
    implementation("com.github.ben-manes.caffeine:caffeine:$caffeineVersion")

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
    testImplementation(platform("org.testcontainers:testcontainers-bom:$testContainersVersion"))
    testImplementation("org.testcontainers:postgresql")
    testImplementation("org.testcontainers:localstack")
    testImplementation("org.testcontainers:junit-jupiter")
    testImplementation("net.javacrumbs.shedlock:shedlock-test-support:$shedLockVersion")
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
    // One fork: each extra fork boots its own Postgres container and Spring
    // contexts, which costs more than it saves. Within one JVM, Spring reuses
    // cached contexts across test classes.
    maxParallelForks = 1
    finalizedBy(tasks.jacocoTestReport)
}

ktlint {
    version.set("1.4.0")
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
