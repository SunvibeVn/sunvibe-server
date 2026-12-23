plugins {
    java
    id("org.springframework.boot")
}

dependencies {
    implementation(project(":modules:shared-service"))
    implementation(project(":modules:auth-service"))
    implementation(project(":modules:listing-service"))
    implementation(project(":modules:property-service"))
    implementation(project(":modules:acquisition-service"))
    implementation(project(":modules:survey-service"))
    implementation(project(":modules:brokerage-service"))
    implementation(project(":modules:notification-service"))
    implementation(project(":modules:media-library"))

    // For GET /actuator/health, its only open path (application.yml, management). It also keeps request metrics in memory,
    // which nothing reads yet
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-web")
    // OpenAPI docs at /v3/api-docs and Swagger UI (disabled in the prod profile)
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.1.1")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("com.h2database:h2")
    // PostgreSQL in Docker for the Flyway migration test (FlywayPostgresMigrationTest); needs Docker locally and in CI
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    // survey-media spec A-15: the object store contract on MinIO in the build (R2 itself: r2ContractTest)
    testImplementation("org.testcontainers:testcontainers-minio")
    testImplementation(platform("software.amazon.awssdk:bom:2.57.8"))
    testImplementation("software.amazon.awssdk:s3")
    testImplementation("software.amazon.awssdk:apache-client")
    // Source-level module boundary test (ModuleBoundaryArchTest, ADR-009); core library only, not managed by the Boot BOM
    testImplementation("com.tngtech.archunit:archunit:1.5.1")
    // The wire check: every answer of the API tests against the committed contract (vn.sunvibe.contract)
    testImplementation("com.networknt:json-schema-validator:2.0.0")
    // MediaTestStoreReset, a launcher session listener that empties the media test store before a test run (SV-264)
    testImplementation("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> {
    useJUnitPlatform()
    // A failure shows its message and cause in the build output, also on the CI runner (SV-068, SV-069)
    testLogging {
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
    // The API tests keep more than twenty Spring contexts, each with its own database on one PostgreSQL container, plus
    // the check limits test's 50-space answers. Past 1 GB the JVM stalled in GC while loading a context
    // (property-create intake, 2026-11-06)
    maxHeapSize = "2g"
    // The contract the wire check reads; exportOpenApi writes this file and never reads it
    systemProperty("contract.file", rootProject.file("api/openapi.json").absolutePath)
    // The media test store lives in this build folder (MediaTestStoreReset.root()), so a run in another checkout
    // never empties it (SV-271)
    systemProperty("media.test.dir", layout.buildDirectory.get().asFile.absolutePath)
}

// The contract export runs only through exportOpenApi, so a normal build never rewrites api/openapi.json. The tagged
// survey-media jobs (plan PD-7) run only through their own tasks: they need a production-size copy, R2 test
// credentials, a real clamd or the owner's phone corpus.
tasks.named<Test>("test") {
    useJUnitPlatform {
        excludeTags("openapi-export", "migration-timing", "r2-contract", "real-clamd", "phone-corpus")
    }
    // CI runs this task in parts, side by side (SV-322): a file of "include|exclude <class file>" lines, written by
    // scripts/ci/plan-test-part.mjs. Without the property, as on a developer's machine, every class runs.
    providers.gradleProperty("testPart").orNull?.let { part ->
        rootProject.file(part).forEachLine { line ->
            val (verb, classFile) = line.split(" ")
            if (verb == "include") include(classFile) else exclude(classFile)
        }
    }
    // A contract-only edit re-runs the wire check. Not on exportOpenApi, which writes this file
    inputs.file(rootProject.file("api/openapi.json"))
    // The other files outside the source folders that these tests read: compose files, runbook SQL, a corpus of another
    // module. An edit of one re-runs the task (SV-395); scripts/tests/app-test-inputs.test.mjs keeps the list complete
    inputs.files(
        rootProject.fileTree("docker"),
        rootProject.fileTree("scripts/dev"),
        // A filled env file there is local and secret (.gitignore): no test reads it
        rootProject.fileTree("scripts/ops") { exclude("env/*.env") },
        rootProject.file("modules/auth-service/src/test/resources/auth/identifier-corpus.json"),
    ).withPropertyName("repositoryFiles").withPathSensitivity(PathSensitivity.RELATIVE)
    // MediaTestStoreReset empties the media test store before the run (SV-264). This task only: exportOpenApi and the
    // tagged tasks share the classpath and must not wipe the store under a running build
    systemProperty("media.test.reset", "true")
    // A full heap ends the test JVM with an error instead of a run that hangs for hours (SV-271). It acts only when an
    // OutOfMemoryError is thrown: a heap that thrashes in GC just below full can still stall the run
    jvmArgs("-XX:+ExitOnOutOfMemoryError")
}

// ./gradlew :app:r2ContractTest: the object store contract against a Cloudflare R2 test bucket (survey-media spec
// A-15, plan PD-7); it reads the endpoint, the two bucket names and the access key pair from the R2_TEST_* variables
// that R2MediaObjectStoreContractTest names, and fails without them. Run before go-live.
tasks.register<Test>("r2ContractTest") {
    description = "Runs the media object store contract against a Cloudflare R2 test bucket (plan PD-7)."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform {
        includeTags("r2-contract")
    }
    outputs.upToDateWhen { false }
}

// ./gradlew :app:realClamdTest: the ClamAV adapter against a real clamd container (survey-media spec A-15, plan PD-7);
// slow (the image loads its signatures), so it runs in its own CI job and before go-live.
tasks.register<Test>("realClamdTest") {
    description = "Runs the ClamAV adapter against a real clamd container (plan PD-7)."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform {
        includeTags("real-clamd")
    }
    outputs.upToDateWhen { false }
}

// ./gradlew :app:phoneCorpusTest: the processing container on the owner's real phone photos (survey-media SM-1,
// plan PD-6, SV-042); needs SUNVIBE_PHONE_CORPUS_DIR (photos outside git) and fails without it.
tasks.register<Test>("phoneCorpusTest") {
    description = "Runs the processing container on the phone corpus of SUNVIBE_PHONE_CORPUS_DIR (plan PD-6)."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform {
        includeTags("phone-corpus")
    }
    outputs.upToDateWhen { false }
}

// ./gradlew :app:migrationTimingTest: times the survey-media index build and VALIDATE on a production-size copy
// (survey-media plan PD-8). Needs Docker and a few GB of disk; prints the timings and the locks held.
tasks.register<Test>("migrationTimingTest") {
    description = "Times the survey-media migrations 4 and 5 on a synthetic three-year copy (plan PD-8)."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform {
        includeTags("migration-timing")
    }
    testLogging {
        showStandardStreams = true
    }
    outputs.upToDateWhen { false }
}

// ./gradlew exportOpenApi -> api/openapi.json (commit it). Uses the H2 test profile, so no database is needed.
tasks.register<Test>("exportOpenApi") {
    description = "Writes the OpenAPI contract to api/openapi.json."
    group = "documentation"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform {
        includeTags("openapi-export")
    }
    systemProperty("openapi.output", rootProject.file("api/openapi.json").absolutePath)
    outputs.upToDateWhen { false }
}