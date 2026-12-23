package vn.sunvibe;

import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * Counts the SQL statements Hibernate prepares for one measured piece of work, and only for it: those of the calling
 * thread, or those of the HTTP requests served meanwhile. Hibernate's own statistics count every thread of the
 * application, so a scheduled job that runs during a measurement adds its statements to the count. Statements left out
 * are kept, with their thread, so a failed assertion can show what else ran. Tests that use it import {@link Config}.
 * The listing tests' {@code vn.sunvibe.property.StatementCounter} counts the JDBC executions of the calling thread
 * through a wrapped DataSource and cannot see a request served on another thread; both may sit in one context.
 */
public final class HibernateStatementCounter implements StatementInspector {

	private static final HibernateStatementCounter INSTANCE = new HibernateStatementCounter();

	private final AtomicReference<Window> window = new AtomicReference<>();

	private HibernateStatementCounter() {
	}

	/** The statements the calling thread prepares while {@code work} runs. */
	public static Measured onThisThread(Work work) throws Exception {
		Thread caller = Thread.currentThread();
		return INSTANCE.measure(work, thread -> thread == caller);
	}

	/**
	 * The statements prepared inside HTTP requests (a thread with a bound Spring request) while {@code work} runs: the
	 * requests it sends to the test server, which serves them on its own threads. Hibernate inspects a statement on the
	 * thread that prepares it, so the request bound to that thread decides. A statement a filter runs after Spring's
	 * request filter ended the request is not counted.
	 */
	public static Measured ofRequests(Work work) throws Exception {
		return INSTANCE.measure(work, thread -> RequestContextHolder.getRequestAttributes() != null);
	}

	private Measured measure(Work work, Filter filter) throws Exception {
		Window started = new Window(filter);
		if (!window.compareAndSet(null, started)) {
			throw new IllegalStateException("Statements are being counted already.");
		}
		try {
			work.run();
		} finally {
			window.set(null);
		}
		return new Measured(started.counted.get(), List.copyOf(started.others));
	}

	@Override
	public String inspect(String sql) {
		Window open = window.get();
		if (open != null) {
			Thread thread = Thread.currentThread();
			if (open.filter.counts(thread)) {
				open.counted.incrementAndGet();
			} else {
				open.others.add(thread.getName() + ": " + sql.substring(0, Math.min(sql.length(), 120)));
			}
		}
		return sql;
	}

	/** The measured statements, and the others that ran meanwhile ({@code thread: start of the statement}). */
	public record Measured(long statements, List<String> others) {
	}

	/** The measured work. */
	@FunctionalInterface
	public interface Work {
		void run() throws Exception;
	}

	@FunctionalInterface
	private interface Filter {
		boolean counts(Thread thread);
	}

	private static final class Window {

		private final Filter filter;
		private final AtomicLong counted = new AtomicLong();
		private final Queue<String> others = new ConcurrentLinkedQueue<>();

		private Window(Filter filter) {
			this.filter = filter;
		}
	}

	/** Installs the counter in the application's Hibernate; it counts nothing outside a measurement. */
	@TestConfiguration(proxyBeanMethods = false)
	public static class Config {

		@Bean
		HibernatePropertiesCustomizer hibernateStatementCounter() {
			return properties -> properties.put(AvailableSettings.STATEMENT_INSPECTOR, INSTANCE);
		}
	}
}
