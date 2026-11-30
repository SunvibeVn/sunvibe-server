rootProject.name = "sunvibe-server"

// Main Module
include("app")

// domain modules
include("modules:auth-service")
include("modules:listing-service")
include("modules:property-service")
include("modules:acquisition-service")
include("modules:survey-service")
include("modules:brokerage-service")
include("modules:notification-service")
include("modules:shared-service")
// the stateless media library of survey-service and listing-service (ADR-013 decision 2, ADR-003 amendment A003-1)
include("modules:media-library")

@Suppress("UnstableApiUsage")
dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.8.0"
}