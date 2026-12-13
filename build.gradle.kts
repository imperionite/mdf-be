import org.gradle.api.tasks.testing.Test

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(ktorLibs.plugins.ktor)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ktlint)
}

group = "com.imperionite.mdfapi"
version = "1.0.0-SNAPSHOT"

application {
    mainClass = "com.imperionite.mdfapi.MainKt"
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(ktorLibs.serialization.kotlinx.json)
    implementation(ktorLibs.server.callLogging)
    implementation(ktorLibs.server.contentNegotiation)
    implementation(ktorLibs.server.core)
    implementation(ktorLibs.server.auth)
    implementation(libs.nimbus.jose.jwt)
    implementation(ktorLibs.server.cors)
    implementation(ktorLibs.server.netty)
    implementation(ktorLibs.server.statusPages)
    implementation(libs.logback.classic)
    implementation(libs.hikari)
    implementation(libs.postgresql)
    implementation(libs.flyway.core)
    implementation(libs.flyway.database.postgresql)
    implementation(libs.dotenv.kotlin)

    testImplementation(kotlin("test"))
    testImplementation(ktorLibs.server.testHost)
}

val integrationTestSourceSet = sourceSets.create("integrationTest") {
    compileClasspath += sourceSets["main"].output
    runtimeClasspath += sourceSets["main"].output
}

configurations[integrationTestSourceSet.implementationConfigurationName]
    .extendsFrom(configurations["testImplementation"])

configurations[integrationTestSourceSet.runtimeOnlyConfigurationName]
    .extendsFrom(configurations["testRuntimeOnly"])

tasks.register<Test>("integrationTest") {
    description = "Runs PostgreSQL integration tests against the dedicated test database."
    group = "verification"

    dependsOn(integrationTestSourceSet.classesTaskName)

    testClassesDirs = integrationTestSourceSet.output.classesDirs
    classpath = integrationTestSourceSet.runtimeClasspath

    shouldRunAfter(tasks.test)
}

tasks.register<JavaExec>("runMigrations") {
    group = "database"
    description = "Applies pending MDF PostgreSQL database migrations."

    dependsOn(tasks.named("classes"))

    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set(
        "com.imperionite.mdfapi.database.MigrationMainKt",
    )
}

tasks.named("check") {
    dependsOn("ktlintCheck")
}

tasks.register<JavaExec>("runTestMigrations") {
    group = "database"
    description = "Applies pending MDF PostgreSQL migrations to the dedicated integration-test database."

    dependsOn(tasks.named("classes"))

    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.imperionite.mdfapi.database.MigrationMainKt")
    args("test")
}
