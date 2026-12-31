package vn.sunvibe.architecture;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

/**
 * Layer direction inside listing-service (backend-architecture.md, layer-guide.md, domain-layer.md; listing-publish
 * E06-S1 spec E06S1-D14, LC-17), the same rules as {@link BrokerageLayerArchTest}: the domain depends on no other layer,
 * the port's records included, and on no framework (pure Java), the application only on the domain, and infrastructure
 * never on presentation; the anonymous controller's dependencies and the one caller of the signal use case
 * (listing-publish E06-S7). Pinned before listing-publish E06-S9 (spec section 8.1), which keeps these tests as they are
 * but for the edits its section 8.3 lists.
 */
class ListingLayerArchTest {

	private static final String ROOT = "vn.sunvibe.listing.core";
	private static final String DOMAIN = ROOT + ".domain..";
	private static final String APPLICATION = ROOT + ".application..";
	private static final String INFRASTRUCTURE = ROOT + ".infrastructure..";
	private static final String PRESENTATION = ROOT + ".presentation..";
	private static final String MEDIA_PORTS = ROOT + ".application.shared.external.media.";

	private static JavaClasses classes;

	@BeforeAll
	static void importMainClasses() {
		classes = new ClassFileImporter()
				.withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages(ROOT);
	}

	@Test
	void importedClasses_holdEveryLayer() {
		assertThat(classes.contain(ROOT + ".domain.model.listing.Listing")).isTrue();
		assertThat(classes.contain(ROOT + ".application.service.ListingCommandService")).isTrue();
		assertThat(classes.contain(ROOT + ".infrastructure.persistence.adapter.ListingRepositoryAdapter")).isTrue();
		assertThat(classes.contain(ROOT + ".presentation.controller.ListingController")).isTrue();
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
				.should().dependOnClassesThat().resideInAnyPackage("org.springframework..", "jakarta..")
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

	/**
	 * SV-356 item 1 (listing-publish E06-S11 spec 5.10): the library's scanner and store for dev, test and lan are chosen
	 * by listing's configuration only, never named by a rule, a service or a controller. The public store of these
	 * profiles is another one (listing-publish E06-S14 spec 5.8).
	 */
	@Test
	void mainLayers_useNoDevOnlyMediaClient() {
		noClasses().that().resideInAnyPackage(DOMAIN, APPLICATION, PRESENTATION)
				.should().dependOnClassesThat(name("vn.sunvibe.media.scan.StubMalwareScanner")
						.or(name("vn.sunvibe.media.store.LocalMediaObjectStore"))
						.or(name("vn.sunvibe.media.store.LocalPublicMediaObjectStore")))
				.check(classes);
	}

	/**
	 * listing-publish E06-S7 spec E06S7-D6, PB-12 (ADR-012 decision 1, the architecture test): the anonymous controller
	 * reaches only its use case and the view it answers, the response DTOs, its converter and shared or framework
	 * types, so no repository, aggregate or staff read can feed the public answer.
	 */
	@Test
	void publicController_dependsOnItsUseCaseDtosConverterAndSharedTypesOnly() {
		String controller = ROOT + ".presentation.controller.ListingPublicController";
		assertThat(classes.contain(controller)).isTrue();

		classes().that().haveFullyQualifiedName(controller)
				.should().onlyDependOnClassesThat(resideInAnyPackage("java..", "org.springframework..", "io.swagger..",
						"jakarta..", "lombok..", "vn.sunvibe.shared..", ROOT + ".presentation.dto.response..")
						.or(name(controller))
						.or(name(ROOT + ".application.usecase.ListingPublicQueryUseCase"))
						.or(name(ROOT + ".application.query.ListingPublicView"))
						// listing-search E07-S13 spec E07S13-D6: the list's view and its cards' view
						.or(name(ROOT + ".application.query.ListingPublicListView"))
						.or(name(ROOT + ".application.query.ListingPublicCardView"))
						.or(name(ROOT + ".presentation.converter.ListingPublicResponseConverter"))
						.or(name(ROOT + ".application.usecase.ListingPublicListQuery"))
						.or(name(ROOT + ".domain.model.listing.PublicListOrder")))
				.check(classes);
	}

	/**
	 * listing-detail E07-S4 spec 5.2 (ADR-012 decision 1): the sitemap feed's anonymous controller reaches only its use case
	 * and the view it answers, its response DTOs, its converter and shared or framework types.
	 */
	@Test
	void sitemapController_dependsOnItsUseCaseDtosConverterAndSharedTypesOnly() {
		String controller = ROOT + ".presentation.controller.ListingSitemapController";
		assertThat(classes.contain(controller)).isTrue();

		classes().that().haveFullyQualifiedName(controller)
				.should().onlyDependOnClassesThat(resideInAnyPackage("java..", "org.springframework..", "io.swagger..",
						"jakarta..", "lombok..", "vn.sunvibe.shared..")
						.or(name(controller))
						.or(name(ROOT + ".application.usecase.ListingSitemapQueryUseCase"))
						.or(name(ROOT + ".application.query.ListingSitemapView"))
						.or(name(ROOT + ".presentation.converter.ListingSitemapResponseConverter"))
						.or(name(ROOT + ".presentation.dto.response.ListingSitemapEntriesResponse")))
				.check(classes);
	}

	/**
	 * listing-publish E06-S7 spec E06S7-D13, D6, PB-12: listing's answer to E05's event is called only by the
	 * integration adapter (and implemented by its service), so no controller can reach it over HTTP.
	 */
	@Test
	void signalUseCase_dependedOnOnlyByIntegrationAndItsService() {
		String useCase = ROOT + ".application.usecase.ListingSignalUseCase";
		JavaClasses all = new ClassFileImporter()
				.withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("vn.sunvibe");
		assertThat(all.contain(useCase)).isTrue();

		noClasses().that().resideOutsideOfPackage("vn.sunvibe.integration..")
				.and().doNotHaveFullyQualifiedName(ROOT + ".application.service.ListingSignalService")
				.and().doNotHaveFullyQualifiedName(useCase)
				.should().dependOnClassesThat().haveFullyQualifiedName(useCase)
				.check(all);
	}

	/**
	 * listing-detail E07-S4 spec E07S4-D3: what the page signal asks of listing is asked only by the integration package
	 * (and answered by its service), so no controller tells anybody whether a hidden listing exists.
	 */
	@Test
	void pageSignalUseCase_dependedOnOnlyByIntegrationAndItsService() {
		String useCase = ROOT + ".application.usecase.ListingPageSignalUseCase";
		JavaClasses all = mainClassesOfTheApp();
		assertThat(all.contain(useCase)).isTrue();

		noClasses().that().resideOutsideOfPackage("vn.sunvibe.integration..")
				.and().doNotHaveFullyQualifiedName(ROOT + ".application.service.ListingPageSignalService")
				.and().doNotHaveFullyQualifiedName(useCase)
				.should().dependOnClassesThat().haveFullyQualifiedName(useCase)
				.check(all);
	}

	/**
	 * listing-publish E06-S7c spec E06S7c-D12, LJ-21: the listing job's use case is used only by its job and its service,
	 * so no controller or other module reaches a run, and the job is a scheduled trigger of listing's infrastructure.
	 */
	@Test
	void evaluationUseCase_dependedOnOnlyByItsJobAndService() {
		String useCase = ROOT + ".application.usecase.ListingEvaluationUseCase";
		JavaClasses all = mainClassesOfTheApp();
		assertThat(all.contain(useCase)).isTrue();

		assertAll(
				() -> noClasses().that()
						.doNotHaveFullyQualifiedName(ROOT + ".infrastructure.scheduling.ListingEvaluationJob")
						.and().doNotHaveFullyQualifiedName(ROOT + ".application.service.ListingEvaluationService")
						.and().doNotHaveFullyQualifiedName(useCase)
						.should().dependOnClassesThat().haveFullyQualifiedName(useCase)
						.check(all),
				() -> classes().that().haveSimpleName("ListingEvaluationJob")
						.should().resideInAPackage(ROOT + ".infrastructure.scheduling")
						.check(all));
	}

	/**
	 * listing-publish E06-S12 spec 5.9: the photo run and the sweep have no user, so each use case is used only by its job
	 * and its service; no controller, other service or module reaches a photo of another Sale through them.
	 */
	@Test
	void photoProcessingUseCases_dependedOnOnlyByTheirJobAndService() {
		JavaClasses all = mainClassesOfTheApp();

		assertAll(Stream.of("ListingPhotoProcessing", "ListingPhotoSweep").flatMap(topic -> {
			String useCase = ROOT + ".application.usecase." + topic + "UseCase";
			return Stream.<Executable>of(
					() -> assertThat(all.contain(useCase)).isTrue(),
					() -> noClasses().that()
							.doNotHaveFullyQualifiedName(ROOT + ".infrastructure.scheduling." + topic + "Job")
							.and().doNotHaveFullyQualifiedName(ROOT + ".application.service." + topic + "Service")
							.and().doNotHaveFullyQualifiedName(useCase)
							.should().dependOnClassesThat().haveFullyQualifiedName(useCase)
							.check(all),
					() -> classes().that().haveSimpleName(topic + "Job")
							.should().resideInAPackage(ROOT + ".infrastructure.scheduling")
							.check(all));
		}));
	}

	/**
	 * ADR-013 amendment, point 6 (listing-publish E06-S14 spec 5.8): each view of the public photo store is held by the
	 * classes whose work it is, and only the worker of the copies holds one beside the private files.
	 */
	@Test
	void publicPhotoPorts_heldOnlyByTheirClasses() {
		JavaClasses all = mainClassesOfTheApp();
		String copies = ROOT + ".application.service.ListingPhotoCopyService";
		String configuration = ROOT + ".infrastructure.config.ListingPublicPhotoConfig";
		String publicStore = ROOT + ".infrastructure.media.PublicPhotoStoreAdapter";

		assertAll(
				() -> usedOnlyBy(all, MEDIA_PORTS + "PublicPhotoPutPort", copies, publicStore, configuration),
				() -> usedOnlyBy(all, MEDIA_PORTS + "PublicPhotoDeletePort", copies,
						ROOT + ".application.service.ListingPhotoRemovalService", publicStore, configuration),
				() -> usedOnlyBy(all, MEDIA_PORTS + "PublicPhotoSweepPort",
						ROOT + ".application.service.ListingPublicPhotoSweepService", publicStore, configuration),
				() -> usedOnlyBy(all, MEDIA_PORTS + "PhotoVariantReadPort", copies,
						ROOT + ".infrastructure.media.PhotoVariantReadAdapter", configuration));
	}

	/** ADR-013 amendment, point 6: upload, processing and serving code cannot be given a view of the public store. */
	@Test
	void uploadProcessingServing_reachNoPublicPort() {
		JavaClasses all = mainClassesOfTheApp();
		List<String> services = Stream.of("ListingPhotoCommandService", "ListingPhotoContentService",
				"ListingPhotoProcessingService", "ListingPhotoReadService", "ListingPhotoQueryService",
				"ListingPhotoSweepService").map(service -> ROOT + ".application.service." + service).toList();

		assertAll(
				() -> assertThat(services).allMatch(all::contain),
				() -> noClasses().that(DescribedPredicate.describe("the private photo services",
						(JavaClass type) -> services.contains(type.getName())))
						.should().dependOnClassesThat(name(MEDIA_PORTS + "PublicPhotoPutPort")
								.or(name(MEDIA_PORTS + "PublicPhotoDeletePort"))
								.or(name(MEDIA_PORTS + "PublicPhotoSweepPort"))
								.or(name("vn.sunvibe.media.store.PublicMediaObjectStore")))
						.check(all));
	}

	/**
	 * listing-publish E06-S14 spec 5.1: the copies, their due work, the signal and the sweep have no user, so each use case is
	 * used only by what triggers it and by its service; no controller makes a photo public or takes one away.
	 */
	@Test
	void photoCopyUseCases_dependedOnOnlyByTheirCallers() {
		JavaClasses all = mainClassesOfTheApp();
		String useCases = ROOT + ".application.usecase.";

		assertAll(
				() -> usedOnlyBy(all, useCases + "ListingPhotoCopyUseCase",
						ROOT + ".infrastructure.scheduling.ListingPhotoCopyJob",
						ROOT + ".infrastructure.scheduling.ListingPhotoCopyRemovalJob",
						ROOT + ".application.service.ListingPhotoCopyService"),
				() -> usedOnlyBy(all, useCases + "ListingPhotoCopySignalUseCase",
						"vn.sunvibe.integration.ListingPhotoCopyAdapter",
						ROOT + ".application.service.ListingPhotoCopySignalService"),
				() -> usedOnlyBy(all, useCases + "ListingPhotoRemovalUseCase",
						"vn.sunvibe.integration.ListingPhotoRemovalAdapter",
						ROOT + ".application.service.ListingPhotoRemovalService"),
				() -> usedOnlyBy(all, useCases + "ListingPublicPhotoSweepUseCase",
						ROOT + ".infrastructure.scheduling.ListingPublicPhotoSweepJob",
						ROOT + ".application.service.ListingPublicPhotoSweepService"));
	}

	/**
	 * listing-publish E06-S13 spec 5.6: the read of a photo's image holds a place, a stream and a deadline, so only the
	 * endpoint that ends them opens one.
	 */
	@Test
	void photoReadUseCase_dependedOnOnlyByItsControllerAndService() {
		String useCase = ROOT + ".application.usecase.ListingPhotoReadUseCase";
		JavaClasses all = mainClassesOfTheApp();
		assertThat(all.contain(useCase)).isTrue();

		noClasses().that().doNotHaveFullyQualifiedName(ROOT + ".presentation.controller.ListingPhotoReadController")
				.and().doNotHaveFullyQualifiedName(ROOT + ".application.service.ListingPhotoReadService")
				.and().doNotHaveFullyQualifiedName(useCase)
				.should().dependOnClassesThat().haveFullyQualifiedName(useCase)
				.check(all);
	}

	/**
	 * listing-publish E06-S13 spec 5.5: whether the intake is open is asked through its gate and changed through its probes;
	 * nothing else reads or writes the health of listing's photos.
	 */
	@Test
	void photoHealthRepository_dependedOnOnlyByGateProbesAndAdapter() {
		String repository = ROOT + ".domain.repository.PhotoIntakeHealthDomainRepository";
		JavaClasses all = mainClassesOfTheApp();
		assertThat(all.contain(repository)).isTrue();

		noClasses().that().doNotHaveFullyQualifiedName(ROOT + ".application.shared.PhotoIntakeGate")
				.and().doNotHaveFullyQualifiedName(ROOT + ".application.shared.PhotoHealthProbes")
				.and().doNotHaveFullyQualifiedName(ROOT + ".infrastructure.persistence.adapter.PhotoIntakeHealthAdapter")
				.and().doNotHaveFullyQualifiedName(repository)
				.should().dependOnClassesThat().haveFullyQualifiedName(repository)
				.check(all);
	}

	/**
	 * listing-publish E06-S9 spec E06S9-D8, ST-16: the system archive (no actor) is used only by E05's consumer, the
	 * listing job's service and its own service, so no controller can reach it over HTTP.
	 */
	@Test
	void agreementEndUseCase_dependedOnOnlyBySignalEvaluationAndItsService() {
		String useCase = ROOT + ".application.usecase.ListingAgreementEndUseCase";
		JavaClasses all = mainClassesOfTheApp();
		assertThat(all.contain(useCase)).isTrue();

		noClasses().that().doNotHaveFullyQualifiedName(ROOT + ".application.service.ListingSignalService")
				.and().doNotHaveFullyQualifiedName(ROOT + ".application.service.ListingEvaluationService")
				.and().doNotHaveFullyQualifiedName(ROOT + ".application.service.ListingAgreementEndService")
				.and().doNotHaveFullyQualifiedName(useCase)
				.should().dependOnClassesThat().haveFullyQualifiedName(useCase)
				.check(all);
	}

	/**
	 * E06S7c-D4, plan E06S7c-P9, LJ-21: the job's repository methods are called only by its service, and the fingerprint
	 * delete only by listing's consumer of E05's event, so the fingerprints are never a source of visibility.
	 */
	@Test
	void fingerprintMethods_calledOnlyByTheJobAndTheConsumer() {
		JavaClasses all = mainClassesOfTheApp();
		String repository = ROOT + ".domain.repository.ListingDomainRepository";
		Set<String> jobMethods = Set.of("findPublishedListingIdsAfter", "findPublicationCandidates", "saveFingerprint",
				"claimEvaluationLease", "releaseEvaluationLease");

		assertAll(
				() -> noClasses().that()
						.doNotHaveFullyQualifiedName(ROOT + ".application.service.ListingEvaluationService")
						.should().callMethodWhere(DescribedPredicate.describe(
								"a call of the listing job's repository methods",
								(JavaMethodCall call) -> call.getTargetOwner().getFullName().equals(repository)
										&& jobMethods.contains(call.getName())))
						.check(all),
				() -> noClasses().that()
						.doNotHaveFullyQualifiedName(ROOT + ".application.service.ListingSignalService")
						.should().callMethodWhere(DescribedPredicate.describe("a call of the fingerprint delete",
								(JavaMethodCall call) -> call.getTargetOwner().getFullName().equals(repository)
										&& call.getName().equals("deleteFingerprints")))
						.check(all));
	}

	/**
	 * listing-detail E07-S4 spec E07S4-D7: outside a put live, a resume and a reinstatement, only the freshness record and
	 * the listing job move the time of a publication's last public change.
	 */
	@Test
	void markPublicChanged_calledOnlyByTheFreshnessCommandAndTheJob() {
		String repository = ROOT + ".domain.repository.ListingDomainRepository";

		noClasses().that()
				.doNotHaveFullyQualifiedName(ROOT + ".application.service.ListingCommandService")
				.and().doNotHaveFullyQualifiedName(ROOT + ".application.service.ListingEvaluationService")
				.should().callMethodWhere(DescribedPredicate.describe("a call of the last public change's mark",
						(JavaMethodCall call) -> call.getTargetOwner().getFullName().equals(repository)
								&& call.getName().equals("markPublicChanged")))
				.check(mainClassesOfTheApp());
	}

	/** The type exists, and beside itself only those classes use it; one that does not exist yet may. */
	private static void usedOnlyBy(JavaClasses all, String type, String... users) {
		assertThat(all.contain(type)).isTrue();
		Set<String> allowed = Stream.concat(Stream.of(type), Stream.of(users)).collect(Collectors.toSet());
		noClasses().that(DescribedPredicate.describe("are none of " + allowed,
				(JavaClass user) -> !allowed.contains(outermost(user))))
				.should().dependOnClassesThat(DescribedPredicate.describe("are " + type,
						(JavaClass used) -> outermost(used).equals(type)))
				.check(all);
	}

	/** A nested class belongs to the one it stands in. */
	private static String outermost(JavaClass type) {
		int nested = type.getName().indexOf('$');
		return nested < 0 ? type.getName() : type.getName().substring(0, nested);
	}

	private static JavaClasses mainClassesOfTheApp() {
		return new ClassFileImporter()
				.withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
				.importPackages("vn.sunvibe");
	}
}
