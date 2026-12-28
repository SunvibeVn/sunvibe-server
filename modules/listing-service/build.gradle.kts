// Listing service module - business logic only
dependencies {
    implementation(project(":modules:shared-service"))
    // The stateless media library of listing photos (ADR-013 decision 2)
    implementation(project(":modules:media-library"))
    testImplementation(testFixtures(project(":modules:shared-service")))
}