package vn.sunvibe.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.AccessTarget.CodeUnitAccessTarget;
import com.tngtech.archunit.core.domain.AccessTarget.FieldAccessTarget;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.properties.HasName;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.tngtech.archunit.lang.syntax.elements.GivenClassesConjunction;

import jakarta.persistence.AttributeConverter;

import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLead;
import vn.sunvibe.auth.core.application.shared.CurrentUser;
import vn.sunvibe.auth.core.domain.model.user.aggregate.AppUser;
import vn.sunvibe.brokerage.core.domain.model.agreement.BrokerageAgreement;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.property.core.domain.model.property.Property;
import vn.sunvibe.property.core.domain.model.unit.Unit;
import vn.sunvibe.shared.security.CurrentPrincipal;
import vn.sunvibe.survey.core.domain.model.appointment.SurveyAppointment;
import vn.sunvibe.survey.core.domain.model.checklist.SurveyChecklist;
import vn.sunvibe.survey.core.domain.model.media.SurveyMedia;

/**
 * The names and packages of {@code .claude/rules/naming-layout.md}, on the compiled main classes of every feature core
 * (clean-up spec section 5). The name rules N-1 to N-8 read top-level classes only, never the {@code *Impl} that
 * MapStruct generates, and fail on a package that holds no class, so an empty package is a finding too. The layout rules
 * N-9 to N-11 read nested classes too, and N-10 and N-11 stay green once a package is gone. The word rules at the end
 * follow the word table of the same file.
 */
class NamingConventionArchTest {

	private static final String CORE = "vn.sunvibe.*.core";
	private static final String PRESENTATION_CONVERTER = CORE + ".presentation.converter..";
	private static final String PRESENTATION_RESOLVER = CORE + ".presentation.resolver..";
	private static final String PERSISTENCE_MAPPER = CORE + ".infrastructure.persistence.mapper..";
	private static final String PERSISTENCE_CONVERTER = CORE + ".infrastructure.persistence.converter..";
	private static final String PERSISTENCE_REPOSITORY = CORE + ".infrastructure.persistence.repository..";
	private static final String PERSISTENCE_ADAPTER = CORE + ".infrastructure.persistence.adapter..";

	/**
	 * N-14: the top-level presentation classes that may still use a repository, rules or an aggregate, each with its
	 * reason; their nested classes follow them. The list only shrinks, and an entry that is no longer needed fails
	 * {@link #presentationDomainAllowlist_everyEntryIsStillNeeded}. {@code PropertyController} came with the wider rule of
	 * SV-278: it is no new use, the rule did not see it before.
	 */
	private static final Map<String, String> PRESENTATION_DOMAIN_ALLOWLIST = Map.of(
			"vn.sunvibe.survey.core.presentation.converter.ChecklistResponseConverter",
			"ChecklistView hands SurveyChecklist and SurveyAppointment to it (spec 4.2), and it dates the owner form"
					+ " with SurveyTimeRules.vietnamDate; moving either into the view changes ChecklistViewAssembler"
					+ " (application/shared)",
			"vn.sunvibe.property.core.presentation.converter.PropertyCreateResponseConverter",
			"PropertyFindByIdUseCase returns the Property aggregate; a result record would change that use case and"
					+ " PropertyFindByIdService, outside presentation (W31 plan Task E1)",
			"vn.sunvibe.property.core.presentation.controller.property.PropertyController",
			"hands the Property of the same use case to PropertyCreateResponseConverter, and leaves with it");

	/** N-13: the ways a servlet request, or Spring's web request around it, names the signed-in caller. */
	private static final Set<String> CALLER_OF_REQUEST = Set.of("getUserPrincipal", "getRemoteUser", "isUserInRole");

	/** N-14: the aggregates the {@code *LayerArchTest} classes name. */
	private static final Set<String> AGGREGATES = Set.of(
			AppUser.class.getName(), OwnerLead.class.getName(), Property.class.getName(), Unit.class.getName(),
			SurveyAppointment.class.getName(), SurveyChecklist.class.getName(), SurveyMedia.class.getName(),
			BrokerageAgreement.class.getName(), Listing.class.getName());

	private static JavaClasses classes;

	@BeforeAll
	static void importMainClasses() {
		classes = new ClassFileImporter()
				.withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("vn.sunvibe");
	}

	/** Clean-up spec N-1. */
	@Test
	void presentationConverters_endWithConverter() {
		topLevelClassesIn(PRESENTATION_CONVERTER).should().haveSimpleNameEndingWith("Converter").check(classes);
	}

	/** Clean-up spec N-2. */
	@Test
	void persistenceMappers_endWithMapper() {
		topLevelClassesIn(PERSISTENCE_MAPPER).should().haveSimpleNameEndingWith("Mapper").check(classes);
	}

	/** Clean-up spec N-3. */
	@Test
	void persistenceConverters_endWithAttributeConverter() {
		topLevelClassesIn(PERSISTENCE_CONVERTER).should().haveSimpleNameEndingWith("AttributeConverter").check(classes);
	}

	/** Clean-up spec N-4. */
	@Test
	void attributeConverters_resideInPersistenceConverter() {
		classes().that().implement(AttributeConverter.class)
				.should().resideInAPackage(PERSISTENCE_CONVERTER)
				.check(classes);
	}

	/** Clean-up spec N-5. */
	@Test
	void presentationResolvers_endWithResolver() {
		topLevelClassesIn(PRESENTATION_RESOLVER).should().haveSimpleNameEndingWith("Resolver").check(classes);
	}

	/** Clean-up spec N-6. */
	@Test
	void jpaRepositories_endWithJpaRepository() {
		topLevelClassesIn(PERSISTENCE_REPOSITORY).should().haveSimpleNameEndingWith("JpaRepository").check(classes);
	}

	/** Clean-up spec N-7: package-private helpers may stay beside their adapter. */
	@Test
	void publicPersistenceAdapters_endWithAdapter() {
		topLevelClassesIn(PERSISTENCE_ADAPTER).and().arePublic().should().haveSimpleNameEndingWith("Adapter")
				.check(classes);
	}

	/** Clean-up spec N-8: each of the three words has one meaning, so it has one home. */
	@Test
	void mappingNames_resideInTheirPackage() {
		CompositeArchRule
				.of(topLevelClassesIn(CORE + "..").and().haveSimpleNameEndingWith("Mapper")
						.should().resideInAPackage(PERSISTENCE_MAPPER))
				.and(topLevelClassesIn(CORE + "..").and().haveSimpleNameEndingWith("Converter")
						.should().resideInAnyPackage(PRESENTATION_CONVERTER, PERSISTENCE_CONVERTER))
				.and(topLevelClassesIn(CORE + "..").and().haveSimpleNameEndingWith("Resolver")
						.should().resideInAPackage(PRESENTATION_RESOLVER))
				.check(classes);
	}

	/**
	 * Clean-up spec N-9: a use case package holds interfaces and the records and exceptions they publish, never an
	 * implementation.
	 */
	@Test
	void useCases_holdNoServiceOrComponent() {
		noClasses().that().resideInAPackage(CORE + ".application.usecase..")
				.should().beAnnotatedWith(Service.class)
				.orShould().beAnnotatedWith(Component.class)
				.check(classes);
	}

	/** Clean-up spec N-9. */
	@Test
	void noImplPackage() {
		noClasses().should().resideInAPackage(CORE + "..impl..").check(classes);
	}

	/** Clean-up spec N-10: ports live in {@code application/shared/external/}. */
	@Test
	void noPortsUnderUseCase() {
		noClasses().should().resideInAPackage(CORE + ".application.usecase.external..").check(classes);
	}

	/** Clean-up spec N-10: a scheduled trigger is not HTTP presentation. */
	@Test
	void noScheduledMethodInPresentation() {
		noMethods().that().areDeclaredInClassesThat().resideInAPackage(CORE + ".presentation..")
				.should().beAnnotatedWith(Scheduled.class)
				.check(classes);
	}

	/** Clean-up spec N-11: written without {@code that()}, so it stays green once the folders are gone. */
	@Test
	void domainModel_hasNoKindFolder() {
		noClasses().should().resideInAnyPackage(CORE + ".domain.model.aggregate", CORE + ".domain.model.vo",
				CORE + ".domain.model.enums").check(classes);
	}

	/** Clean-up spec N-12: package-private helpers such as the auth API docs may stay beside their controller. */
	@Test
	void publicControllers_endWithController() {
		topLevelClassesIn(CORE + ".presentation.controller..").and().arePublic()
				.should().haveSimpleNameEndingWith("Controller").check(classes);
	}

	/**
	 * Clean-up spec N-13: a converter maps what it is given. The caller comes from a resolver or
	 * {@code CurrentPrincipal}, so no converter fails a request on its own reading of the security context. Since the
	 * W30/W31 plan amendment of 2026-11-08 (SV-272) the rule names {@code CurrentPrincipal} too: spec 4.3 says a
	 * converter reads no security context, and through that reader it would. SV-278 closes the other ways to the caller:
	 * auth's {@code CurrentUser}, any Spring Security type and the request's own methods; reading an address or a
	 * header from the request stays allowed.
	 */
	@Test
	void presentationConverters_doNotReadTheSecurityContext() {
		noClasses().that().resideInAPackage(PRESENTATION_CONVERTER)
				.should().dependOnClassesThat(JavaClass.Predicates.belongToAnyOf(CurrentPrincipal.class, CurrentUser.class)
						.or(JavaClass.Predicates.resideInAPackage("org.springframework.security..")))
				.orShould().accessTargetWhere(readsTheCallerOfTheRequest())
				.check(classes);
	}

	/**
	 * Clean-up spec N-14 (section 4.2): presentation may use domain enums, records and exceptions, but no repository
	 * interface, no class that holds rules ({@code *Policy}, {@code *Rules}) and no aggregate of a {@code *LayerArchTest}.
	 * ArchUnit counts method calls and field reads too, not only imports, but only by the class that owns the method, so
	 * the second condition adds the types a called method takes and returns and those of a read field: an aggregate that
	 * is only passed through counts (SV-278). What stays is in
	 * {@link #PRESENTATION_DOMAIN_ALLOWLIST}, which only shrinks, except that splitting a listed class replaces its entry
	 * with the new classes.
	 */
	@Test
	void presentation_usesNoRepositoryRulesOrAggregate() {
		presentationUsesNoRepositoryRulesOrAggregate(DescribedPredicate.not(allowlistedInPresentation())).check(classes);
	}

	/** N-14: the list only shrinks, so an entry whose class is gone or needs no exception any more has to go (SV-278). */
	@Test
	void presentationDomainAllowlist_everyEntryIsStillNeeded() {
		Set<String> unneeded = new TreeSet<>();
		for (String entry : PRESENTATION_DOMAIN_ALLOWLIST.keySet()) {
			DescribedPredicate<JavaClass> isEntry = DescribedPredicate.describe("are " + entry,
					origin -> topLevelName(origin).equals(entry));
			if (!classes.contain(entry)
					|| !presentationUsesNoRepositoryRulesOrAggregate(isEntry).evaluate(classes).hasViolation()) {
				unneeded.add(entry);
			}
		}
		assertEquals(Set.of(), unneeded, "entries of the N-14 allowlist that no violation needs");
	}

	/**
	 * Clean-up spec N-15 (amendment 2026-11-07): an exception sits in an exception package, or with the contract it
	 * belongs to, a use case or a port, because {@code ModuleBoundaryArchTest} lets an integration adapter read only
	 * those two packages (ADR-009).
	 */
	@Test
	void exceptions_resideInAnExceptionPackage() {
		topLevelClassesIn(CORE + "..").and().haveSimpleNameEndingWith("Exception")
				.should().resideInAnyPackage(CORE + "..exception..", CORE + ".application.usecase..",
						CORE + ".application.shared.external..")
				.check(classes);
	}

	/**
	 * Clean-up spec N-16 (amendment 2026-11-07): {@code domain/policy/} holds only concept folders. Written without
	 * {@code that()} on the package, so it stays green once the package holds no loose class.
	 */
	@Test
	void domainPolicy_hasNoLooseClass() {
		noClasses().that().areTopLevelClasses().should().resideInAPackage(CORE + ".domain.policy").check(classes);
	}

	/**
	 * Naming standard, the word {@code Row} (SV-279): one row as it is stored or read, so a record of the domain or the
	 * projection interface of a JPA query; never an entity or a DTO.
	 */
	@Test
	void rows_areDomainRecordsOrQueryProjections() {
		classes().that().resideInAPackage(CORE + "..").and().haveSimpleNameEndingWith("Row").and().areNotInterfaces()
				.should().beRecords().andShould().resideInAPackage(CORE + ".domain..")
				.check(classes);
		classes().that().resideInAPackage(CORE + "..").and().haveSimpleNameEndingWith("Row").and().areInterfaces()
				.should().resideInAPackage(PERSISTENCE_REPOSITORY)
				.check(classes);
	}

	/**
	 * Naming standard, the words {@code Checks} and {@code Steps} (SV-279): collaborators of a use case implementation, so
	 * they sit beside it, and neither is the use case.
	 */
	@Test
	void checksAndSteps_areCollaboratorsOfAService() {
		checksAndSteps().should().resideInAPackage(CORE + ".application.service..")
				.andShould().notBeAnnotatedWith(Service.class)
				.andShould().notBeAssignableTo(JavaClass.Predicates.simpleNameEndingWith("UseCase"))
				.check(classes);
	}

	/** The same words: they run in the transaction of their caller, so neither annotation nor template opens one. */
	@Test
	void checksAndSteps_openNoTransaction() {
		checksAndSteps().should().onlyDependOnClassesThat().resideOutsideOfPackage("org.springframework.transaction..")
				.check(classes);
	}

	private static GivenClassesConjunction checksAndSteps() {
		return classes().that().resideInAPackage(CORE + "..").and(HasName.Predicates.nameMatching(".*(Checks|Steps)"));
	}

	private static ArchRule presentationUsesNoRepositoryRulesOrAggregate(DescribedPredicate<JavaClass> origins) {
		return CompositeArchRule
				.of(noClasses().that().resideInAPackage(CORE + ".presentation..").and(origins)
						.should().dependOnClassesThat(repositoryRulesOrAggregate()))
				.and(classes().that().resideInAPackage(CORE + ".presentation..").and(origins)
						.should(useNoMemberThatPasses(repositoryRulesOrAggregate())));
	}

	/** Reads the erased types of a call or field and, for a method of the imported classes, its type arguments too. */
	private static ArchCondition<JavaClass> useNoMemberThatPasses(DescribedPredicate<JavaClass> forbidden) {
		return new ArchCondition<>("use no method or field that passes " + forbidden.getDescription()) {
			@Override
			public void check(JavaClass origin, ConditionEvents events) {
				for (JavaAccess<?> access : origin.getAccessesFromSelf()) {
					Set<JavaClass> types = new HashSet<>();
					if (access.getTarget() instanceof FieldAccessTarget field) {
						types.add(field.getRawType());
					} else if (access.getTarget() instanceof CodeUnitAccessTarget target) {
						types.addAll(target.getRawParameterTypes());
						types.add(target.getRawReturnType());
						target.resolveMember().ifPresent(method -> {
							types.addAll(method.getReturnType().getAllInvolvedRawTypes());
							method.getParameterTypes().forEach(type -> types.addAll(type.getAllInvolvedRawTypes()));
						});
					}
					types.stream().filter(forbidden).forEach(type -> events.add(SimpleConditionEvent.violated(origin,
							access.getDescription() + " passes " + type.getName())));
				}
			}
		};
	}

	private static DescribedPredicate<JavaAccess<?>> readsTheCallerOfTheRequest() {
		return DescribedPredicate.describe("the target reads the caller of a request",
				access -> CALLER_OF_REQUEST.contains(access.getName()));
	}

	private static DescribedPredicate<JavaClass> allowlistedInPresentation() {
		return DescribedPredicate.describe("on the N-14 allowlist",
				origin -> PRESENTATION_DOMAIN_ALLOWLIST.containsKey(topLevelName(origin)));
	}

	private static DescribedPredicate<JavaClass> repositoryRulesOrAggregate() {
		DescribedPredicate<JavaClass> inDomain = JavaClass.Predicates.resideInAPackage(CORE + ".domain..");
		return DescribedPredicate.describe("a domain repository interface, Policy or Rules class, or an aggregate",
				target -> {
					if (AGGREGATES.contains(target.getName())) {
						return true;
					}
					if (!inDomain.test(target) || target.isEnum() || target.isRecord()) {
						return false;
					}
					String name = target.getSimpleName();
					return target.isInterface() && name.endsWith("Repository")
							|| name.endsWith("Policy") || name.endsWith("Rules");
				});
	}

	private static String topLevelName(JavaClass javaClass) {
		JavaClass current = javaClass;
		while (current.getEnclosingClass().isPresent()) {
			current = current.getEnclosingClass().get();
		}
		return current.getName();
	}

	private static GivenClassesConjunction topLevelClassesIn(String packageIdentifier) {
		return classes().that().resideInAPackage(packageIdentifier)
				.and().areTopLevelClasses()
				.and().haveSimpleNameNotEndingWith("Impl");
	}
}
