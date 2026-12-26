package vn.sunvibe.shared.testsupport;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.TreeMap;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;

/**
 * What an entity writes, by the name of the column. A round trip through a mapper does not notice when the way out and
 * the way back swap the same two columns; the rows already stored would be read wrongly then (SV-280). For the tests of
 * the feature modules, which take it as the test fixtures of shared-service.
 */
public final class StoredColumns {

    private StoredColumns() {
    }

    /** The columns that are not null. */
    public static Map<String, Object> of(Object entity) {
        Map<String, Object> columns = new TreeMap<>();
        for (Field field : entity.getClass().getDeclaredFields()) {
            if (field.isAnnotationPresent(EmbeddedId.class)) {
                columns.putAll(of(valueOf(field, entity)));
            } else if (field.isAnnotationPresent(Column.class) && valueOf(field, entity) != null) {
                columns.put(field.getAnnotation(Column.class).name(), valueOf(field, entity));
            }
        }
        return columns;
    }

    /** Name and value by turns. */
    public static Map<String, Object> expected(Object... namesAndValues) {
        Map<String, Object> columns = new TreeMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            if (columns.put((String) namesAndValues[i], namesAndValues[i + 1]) != null) {
                throw new IllegalArgumentException("Named twice: " + namesAndValues[i]);
            }
        }
        return columns;
    }

    private static Object valueOf(Field field, Object entity) {
        try {
            field.setAccessible(true);
            return field.get(entity);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }
}
