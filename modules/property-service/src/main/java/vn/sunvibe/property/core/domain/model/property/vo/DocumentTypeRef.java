package vn.sunvibe.property.core.domain.model.property.vo;

import java.util.Objects;
import vn.sunvibe.property.core.domain.model.shared.ValueObject;

/**
 * The document type a property's document points to, with the two names the document row keeps. It is a reference,
 * not the master data itself: renewal rules are applied when the document is created (its expiry date).
 */
public class DocumentTypeRef extends ValueObject<DocumentTypeRef> {

    private final Integer id;            // null only for a stored row without its master id
    private final String documentName;   // the row's own name; the type's name on a row created here
    private final String name;

    private DocumentTypeRef(Integer id, String documentName, String name) {
        // A stored row may have no master id (the column is nullable, without a foreign key); a new one always has
        if (id != null && id <= 0) {
            throw new IllegalArgumentException("DocumentTypeId must be > 0");
        }
        this.id = id;
        this.documentName = documentName;
        this.name = name;
    }

    public static DocumentTypeRef of(Integer id, String name) {
        return new DocumentTypeRef(id, name, name);
    }

    /** As a stored row holds it: its document name may differ from the type's name. */
    public static DocumentTypeRef stored(Integer id, String documentName, String name) {
        return new DocumentTypeRef(id, documentName, name);
    }

    public Integer getId() {
        return id;
    }

    public String getDocumentName() {
        return documentName;
    }

    public String getName() {
        return name;
    }

    @Override
    protected boolean equalsCore(DocumentTypeRef other) {
        return Objects.equals(id, other.id) && Objects.equals(documentName, other.documentName)
                && Objects.equals(name, other.name);
    }

    @Override
    protected int hashCodeCore() {
        return Objects.hash(id, documentName, name);
    }

    @Override
    public String toString() {
        return "DocumentTypeRef{id=" + id + ", name='" + name + "'}";
    }
}
