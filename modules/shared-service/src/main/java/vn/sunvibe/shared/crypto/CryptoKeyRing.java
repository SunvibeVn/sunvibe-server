package vn.sunvibe.shared.crypto;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/**
 * The keys of one purpose, the active one first: it writes, the retired ones only read. A key is named by the start of a
 * hash of itself, so a name cannot be given to the wrong key and needs no setting of its own.
 */
final class CryptoKeyRing {

    private static final int KEY_LENGTH_BYTES = 32;
    private static final int ID_LENGTH_BYTES = 4;
    /** Part of every stored value through the id: a change makes stored values unreadable. */
    private static final String ID_LABEL = "vn.sunvibe.crypto.key-id:";

    /** One key and the name a stored value gives it. */
    record Key(String id, SecretKeySpec spec) {
    }

    private final List<Key> keys;

    private CryptoKeyRing(List<Key> keys) {
        this.keys = List.copyOf(keys);
    }

    /**
     * @param activeKey   base64 of 32 bytes
     * @param retiredKeys the same, separated by commas; blanks between commas count for nothing
     * @throws IllegalArgumentException if a value is no key; the message names the property, never the value
     */
    static CryptoKeyRing of(String algorithm, String activeKey, String activeProperty,
                            String retiredKeys, String retiredProperty) {
        List<Key> keys = new ArrayList<>();
        keys.add(key(algorithm, activeKey, activeProperty));
        for (String retired : retiredKeys.split(",")) {
            if (!retired.isBlank()) {
                keys.add(key(algorithm, retired.trim(), retiredProperty));
            }
        }
        return new CryptoKeyRing(keys);
    }

    private static Key key(String algorithm, String base64Key, String property) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64Key);
        } catch (IllegalArgumentException e) {
            // Without its cause: the decoder's message quotes a character of the key, and a failed start is logged
            throw new IllegalArgumentException(property + " must be valid base64");
        }
        if (bytes.length != KEY_LENGTH_BYTES) {
            throw new IllegalArgumentException(property + " must decode to exactly " + KEY_LENGTH_BYTES + " bytes");
        }
        return new Key(idOf(bytes), new SecretKeySpec(bytes, algorithm));
    }

    private static String idOf(byte[] key) {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            sha256.update(ID_LABEL.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(sha256.digest(key), 0, ID_LENGTH_BYTES);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is missing", e);
        }
    }

    Key active() {
        return keys.getFirst();
    }

    /** Every key, the active one first. */
    List<Key> all() {
        return keys;
    }

    List<String> ids() {
        return keys.stream().map(Key::id).toList();
    }

    List<String> retiredIds() {
        return ids().subList(1, keys.size());
    }
}
