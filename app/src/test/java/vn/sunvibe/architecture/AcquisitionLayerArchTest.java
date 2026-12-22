package vn.sunvibe.architecture;

import static com.tngtech.archunit.core.domain.JavaCall.Predicates.target;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

/**
 * Layer direction inside acquisition-service (backend-architecture.md, layer-guide.md): the domain depends on no
 * other layer and on no framework (pure Java), the application only on the domain, infrastructure never on presentation
 * (a web filter that needs the controller path or the handler's message belongs to presentation), and only persistence
 * rebuilds a stored object. {@link PresentationLayerArchTest} keeps presentation off infrastructure, in every module.
 */
class AcquisitionLayerArchTest {

	private static final String ROOT = "vn.sunvibe.acquisition.core";
	private static final String DOMAIN = ROOT + ".domain..";
	private static final String APPLICATION = ROOT + ".application..";
	private static final String INFRASTRUCTURE = ROOT + ".infrastructure..";
	private static final String PRESENTATION = ROOT + ".presentation..";

	private static JavaClasses classes;

	@BeforeAll
	static void importMainClasses() {
		classes = new ClassFileImporter()
				.withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages(ROOT);
	}

	@Test
	void importedClasses_everyLayer_isPresent() {
		assertThat(classes.contain(ROOT + ".domain.model.lead.OwnerLead")).isTrue();
		assertThat(classes.contain(ROOT + ".application.service.OwnerIntakeSubmitService")).isTrue();
		assertThat(classes.contain(ROOT + ".presentation.controller.OwnerIntakeController")).isTrue();
	}

	@Test
	void domain_dependsOnNoOtherLayer() {
		noClasses().that().resideInAPackage(DOMAIN)
				.should().dependOnClassesThat().resideInAnyPackage(APPLICATION, INFRASTRUCTURE, PRESENTATION)
				.check(classes);
	}

	@Test
	void domain_dependsOnNoFramework() {
		noClasses().that().resideInAPackage(DOMAIN)
				.should().dependOnClassesThat().resideInAnyPackage("org.springframework..", "jakarta..",
						"tools.jackson..", "com.fasterxml..", "org.hibernate..")
				.check(classes);
	}

	/** Rebuilding a stored lead, consent, territory or History row elsewhere would skip the checks of its factory. */
	@Test
	void load_ofDomainObjects_isCalledOnlyByPersistence() {
		noClasses().that().resideOutsideOfPackage(ROOT + ".infrastructure.persistence..")
				.should().callMethodWhere(target(name("load")).and(target(owner(resideInAPackage(DOMAIN)))))
				.check(classes);
	}

	@Test
	void application_dependsNeitherOnInfrastructureNorOnPresentation() {
		noClasses().that().resideInAPackage(APPLICATION)
				.should().dependOnClassesThat().resideInAnyPackage(INFRASTRUCTURE, PRESENTATION)
				.check(classes);
	}

	@Test
	void infrastructure_doesNotDependOnPresentation() {
		noClasses().that().resideInAPackage(INFRASTRUCTURE)
				.should().dependOnClassesThat().resideInAPackage(PRESENTATION)
				.check(classes);
	}
}
