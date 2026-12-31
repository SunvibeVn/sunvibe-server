package vn.sunvibe.listing.core.infrastructure.config;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;

import vn.sunvibe.listing.core.application.usecase.ListingEvaluationUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoCopyUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoProcessingUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoSweepUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingPublicPhotoSweepUseCase;

/**
 * The listing job is scheduled by the module itself (listing-publish E06-S7c spec E06S7c-D2, LJ-20), as
 * {@code AuthSchedulingConfigTest} holds auth's: in a context with only listing's beans, the job of the scheduling
 * package is registered. The package is scanned, not listed, so a job that lost {@code @Component} fails here too.
 */
class ListingSchedulingConfigTest {

	@Test
	void context_withOnlyListingBeans_registersTheJob() {
		try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
			// the job reads its interval as a Duration ("30s"), as Boot converts it
			context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance());
			context.registerBean(ListingEvaluationUseCase.class, () -> unused(ListingEvaluationUseCase.class));
			// the photo jobs of the package need theirs to be built; the photos' own schedulers are not in this context
			context.registerBean(ListingPhotoProcessingUseCase.class, () -> unused(ListingPhotoProcessingUseCase.class));
			context.registerBean(ListingPhotoSweepUseCase.class, () -> unused(ListingPhotoSweepUseCase.class));
			context.registerBean(ListingPhotoCopyUseCase.class, () -> unused(ListingPhotoCopyUseCase.class));
			context.registerBean(ListingPublicPhotoSweepUseCase.class, () -> unused(ListingPublicPhotoSweepUseCase.class));
			context.register(ListingSchedulingConfig.class);
			context.scan("vn.sunvibe.listing.core.infrastructure.scheduling");
			context.refresh();

			List<String> tasks = context.getBeansOfType(ScheduledTaskHolder.class).values().stream()
					.flatMap(holder -> holder.getScheduledTasks().stream())
					.map(ScheduledTask::toString)
					.toList();

			assertTrue(tasks.stream().anyMatch(task -> task.endsWith(".scheduling.ListingEvaluationJob.evaluate")),
					"ListingEvaluationJob.evaluate in " + tasks);
		}
	}

	/** The use case the job never calls here: its initial delay of 30 seconds keeps it from firing. */
	private static <T> T unused(Class<T> type) {
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> {
			if (method.getDeclaringClass() == Object.class) {
				return switch (method.getName()) {
					case "equals" -> proxy == args[0];
					case "hashCode" -> System.identityHashCode(proxy);
					default -> type.getSimpleName() + " stub";
				};
			}
			throw new UnsupportedOperationException(method.getName() + " is not called by this test");
		}));
	}
}
