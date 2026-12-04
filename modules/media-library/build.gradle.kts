// Media library - the stateless object store, scanner and image processor clients that survey-service and
// listing-service use (ADR-013 decision 2, ADR-003 amendment A003-1): no table, migration, job or Spring state of its
// own. Its only project dependency is shared-service; outside tests it adds only the AWS SDK (.claude/rules/listing-media.md)
dependencies {
    implementation(project(":modules:shared-service"))
    // The S3 API for Cloudflare R2, at the version survey-service pins; the Apache client gives each of the clients its
    // own bounded pool and acquisition timeout
    implementation(platform("software.amazon.awssdk:bom:2.57.8"))
    implementation("software.amazon.awssdk:s3")
    implementation("software.amazon.awssdk:apache-client")
}
