// Shared module (shared-service) - shared libraries, DTOs, utilities, exceptions

// Helpers for the tests of the feature modules (src/testFixtures); no main code sees them
apply(plugin = "java-test-fixtures")

dependencies {
    // Lombok is provided by java-library-convention
    add("testFixturesImplementation", "jakarta.persistence:jakarta.persistence-api")
}