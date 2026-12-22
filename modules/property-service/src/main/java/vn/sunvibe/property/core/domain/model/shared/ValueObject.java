package vn.sunvibe.property.core.domain.model.shared;

public abstract class ValueObject<T> {

    protected abstract boolean equalsCore(T other);

    protected abstract int hashCodeCore();

    @Override
    @SuppressWarnings("unchecked")
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (obj == null || getClass() != obj.getClass()) return false;
        // Same class as this object, and a value object names itself as T
        return equalsCore((T) obj);
    }

    @Override
    public int hashCode() {
        return hashCodeCore();
    }
}
