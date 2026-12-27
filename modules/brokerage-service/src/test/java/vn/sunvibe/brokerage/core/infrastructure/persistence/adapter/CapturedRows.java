package vn.sunvibe.brokerage.core.infrastructure.persistence.adapter;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.List;

import jakarta.persistence.EntityManager;

/**
 * A Spring Data repository of one row for the adapters that map in private methods: {@code saveAndFlush} keeps the row,
 * {@code findNewest} answers it. Any other call fails the test.
 */
final class CapturedRows<E> {

    private E row;

    E row() {
        return row;
    }

    <R> R repository(Class<R> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) ->
                switch (method.getName()) {
                    case "saveAndFlush" -> save(args[0]);
                    case "findNewest" -> List.of(row);
                    default -> throw new UnsupportedOperationException(method.getName());
                }));
    }

    /** The adapter with an entity manager that only detaches. */
    static <A> A withEntityManager(A adapter) {
        EntityManager entityManager = (EntityManager) Proxy.newProxyInstance(EntityManager.class.getClassLoader(),
                new Class<?>[]{EntityManager.class}, (proxy, method, args) -> {
                    if (method.getName().equals("detach")) {
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        try {
            Field field = adapter.getClass().getDeclaredField("entityManager");
            field.setAccessible(true);
            field.set(adapter, entityManager);
            return adapter;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private Object save(Object saved) {
        row = (E) saved;
        return saved;
    }
}
