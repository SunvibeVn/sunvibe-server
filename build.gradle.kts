plugins {
	java
	id("io.spring.dependency-management") version "1.1.7"
	// The one place that names the Spring Boot version: :app applies the plugin, and every module imports its BOM below
	id("org.springframework.boot") version "4.1.1" apply false
}

group = "vn.sunvibe"
version = "0.0.1-SNAPSHOT"

// Apply Spring Boot dependency management to all subprojects
subprojects {
	apply(plugin = "io.spring.dependency-management")
	
	the<io.spring.gradle.dependencymanagement.dsl.DependencyManagementExtension>().apply {
		imports {
			mavenBom(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES)
		}
	}
	
	apply(from = rootProject.file("gradle/conventions/java-library-convention.gradle.kts"))
	
	group = "vn.sunvibe"
	version = "0.0.1-SNAPSHOT"
	
	dependencies {
		implementation("jakarta.persistence:jakarta.persistence-api")
		implementation("jakarta.annotation:jakarta.annotation-api")
		implementation("org.springframework:spring-web")
		implementation("org.springframework.boot:spring-boot-starter-web")
		implementation("org.springframework:spring-tx")
		implementation("org.springframework:spring-context")
		implementation("org.springframework.boot:spring-boot-starter-validation")
		implementation("org.springframework.boot:spring-boot-starter-security")
		implementation("org.springframework.boot:spring-boot-starter-data-jpa")
		implementation("io.github.kronst:snowflake-id-spring-boot-starter:1.0.0")
		implementation("com.fasterxml.jackson.core:jackson-annotations")
		implementation("com.github.f4b6a3:ulid-creator:5.2.3")
		implementation("org.springframework.boot:spring-boot-starter-mail")
		implementation("org.mapstruct:mapstruct:1.6.3")
		annotationProcessor("org.mapstruct:mapstruct-processor:1.6.3")
		// OpenAPI annotations (@Operation, @ApiResponse) for controllers; same version as springdoc 3.1.1 uses
		implementation("io.swagger.core.v3:swagger-annotations-jakarta:2.2.55")

		implementation("org.slf4j:slf4j-api")
	}
}

// Module boundaries (ADR-009 with its amendment A009-1, ADR-003 with A003-1): a feature module may depend only on
// :modules:shared-service and the stateless media library :modules:media-library; the library depends only on
// :modules:shared-service, and shared-service depends on no module. Only :app may depend on any module (it wires the
// adapters). Which feature modules use the library (survey-service and listing-service only) is held by review
// (.claude/rules/listing-media.md), not by checkModuleBoundaries.
// Checks declared project dependencies only; source-level imports: app ModuleBoundaryArchTest (ADR-003/ADR-009).
val boundaryCheckedProjects = subprojects.filter { it.path != ":app" }
boundaryCheckedProjects.forEach { evaluationDependsOn(it.path) }

val checkModuleBoundaries = tasks.register("checkModuleBoundaries") {
	group = "verification"
	description = "Fails if a module depends on another module, except a feature module on :modules:shared-service " +
		"and :modules:media-library, and the library on :modules:shared-service (ADR-009, A009-1)."
	val sharedPath = ":modules:shared-service"
	val mediaLibraryPath = ":modules:media-library"
	val violations = provider {
		boundaryCheckedProjects.flatMap { module ->
			val allowed = when (module.path) {
				sharedPath -> emptySet()
				mediaLibraryPath -> setOf(sharedPath)
				else -> setOf(sharedPath, mediaLibraryPath)
			}
			module.configurations.flatMap { configuration ->
				configuration.dependencies.withType<ProjectDependency>()
					.filter { it.path != module.path && it.path !in allowed }
					.map { "${module.path} -> ${it.path} (${configuration.name})" }
			}
		}.distinct()
	}
	doLast {
		val found = violations.get()
		if (found.isNotEmpty()) {
			throw GradleException(
				"Module boundary violation (ADR-009, ../docs/decisions/ADR-009-cross-module-ports.md, amendment A009-1):\n" +
					found.joinToString("\n") { "  $it" } +
					"\nA feature module may depend only on :modules:shared-service and :modules:media-library, the " +
					"library only on :modules:shared-service, shared-service on no module." +
					"\nFor a call between feature modules, declare a port in the consuming module and put the adapter in " +
					":app (vn.sunvibe.integration); otherwise remove the dependency."
			)
		}
	}
}

tasks.check {
	dependsOn(checkModuleBoundaries)
}
