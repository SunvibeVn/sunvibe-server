// Brokerage service module - brokerage agreements (E05, ADR-003); business logic only
dependencies {
    implementation(project(":modules:shared-service"))
    testImplementation(testFixtures(project(":modules:shared-service")))
}