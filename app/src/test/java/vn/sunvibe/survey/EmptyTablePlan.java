package vn.sunvibe.survey;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import javax.sql.DataSource;

/**
 * The generic plan of a statement ({@code plan_cache_mode = force_generic_plan}, {@code enable_seqscan = off}) on empty
 * copies of its tables, which have the indexes the migrations made. PostgreSQL chooses by the size and the statistics of
 * a table: the rows other tests leave in the shared database, and the moment autovacuum analyses them, made it take
 * another index of a table of two or three pages, where reading every page costs less than one read through the right
 * index. The copies are temporary tables of a transaction that is rolled back: no other test writes to them, autovacuum
 * does not see them, and PostgreSQL plans a table without statistics by fixed defaults, so the choice never changes.
 */
final class EmptyTablePlan {

	private EmptyTablePlan() {
	}

	/**
	 * @param tables     every table the statement reads or writes; one left out is an error, never the real table
	 * @param statement  the SQL with {@code $1, $2 ...}
	 * @param arguments  SQL literals for the parameters, in order
	 */
	static String of(DataSource dataSource, List<String> tables, String statement, List<String> arguments) {
		try (Connection connection = dataSource.getConnection()) {
			connection.setAutoCommit(false);
			try (Statement sql = connection.createStatement()) {
				for (String table : tables) {
					copyEmpty(sql, table);
				}
				sql.execute("SET LOCAL search_path = pg_temp");
				sql.execute("SET LOCAL enable_seqscan = off");
				sql.execute("SET LOCAL plan_cache_mode = force_generic_plan");
				sql.execute("PREPARE empty_table_plan AS " + statement);
				List<String> plan = strings(sql, "EXPLAIN EXECUTE empty_table_plan(" + String.join(", ", arguments) + ")");
				sql.execute("DEALLOCATE empty_table_plan");
				return String.join("\n", plan) + "\n";
			} finally {
				connection.rollback();
			}
		} catch (SQLException e) {
			throw new IllegalStateException(e);
		}
	}

	/** The definitions come from the catalog, so an index that a migration drops or changes is missing or changed here too. */
	private static void copyEmpty(Statement sql, String table) throws SQLException {
		List<String> indexes = strings(sql, "SELECT replace(indexdef, format(' ON %I.%I ', schemaname, tablename),"
				+ " format(' ON pg_temp.%I ', tablename)) FROM pg_indexes WHERE schemaname = current_schema()"
				+ " AND tablename = '" + table + "' ORDER BY indexname");
		assertFalse(indexes.isEmpty(), "no index of " + table);
		sql.execute("CREATE TEMPORARY TABLE " + table + " (LIKE " + table + ")");
		for (String index : indexes) {
			sql.execute(index);
		}
	}

	private static List<String> strings(Statement sql, String query) throws SQLException {
		List<String> values = new ArrayList<>();
		try (ResultSet rows = sql.executeQuery(query)) {
			while (rows.next()) {
				values.add(rows.getString(1));
			}
		}
		return values;
	}
}
