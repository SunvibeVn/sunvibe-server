package vn.sunvibe.shared.crypto;

import lombok.extern.log4j.Log4j2;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;

/**
 * AES-256-GCM field encryption plus an HMAC-SHA256 blind index.
 *
 * <p>Independent keys are used — one for encryption, one for the blind
 * index — so that a compromise of one key doesn't also compromise the
 * other property (confidentiality vs. searchability).
 *
 * <p>Stored forms (SV-223): {@code v1.<key id>.<base64 of IV, ciphertext and tag>} and
 * {@code v1.<key id>.<base64url of the HMAC>}, which fits the 64 characters of its column. Before values named their
 * key they were the bare base64 and the HMAC in hex; neither holds a dot, so the two forms cannot be confused.
 */
@Log4j2
@Component
public class AesGcmCryptoService implements CryptoService {

    private static final int GCM_IV_LENGTH_BYTES = 12;
    private static final int GCM_TAG_LENGTH_BITS = 128;
    private static final char SEPARATOR = '.';
    private static final String VERSION = "v1";

    private final CryptoKeyRing encryptionKeys;
    private final CryptoKeyRing indexKeys;
    private final SecureRandom secureRandom = new SecureRandom();

    public AesGcmCryptoService(
            @Value("${app.crypto.id-card-key}") String encryptionKey,
            @Value("${app.crypto.id-card-index-key}") String indexKey,
            @Value("${app.crypto.id-card-retired-keys:}") String retiredEncryptionKeys,
            @Value("${app.crypto.id-card-retired-index-keys:}") String retiredIndexKeys) {
        this.encryptionKeys = CryptoKeyRing.of("AES", encryptionKey, "app.crypto.id-card-key",
                retiredEncryptionKeys, "app.crypto.id-card-retired-keys");
        this.indexKeys = CryptoKeyRing.of("HmacSHA256", indexKey, "app.crypto.id-card-index-key",
                retiredIndexKeys, "app.crypto.id-card-retired-index-keys");
        List<String> ids = new ArrayList<>(encryptionKeys.ids());
        ids.addAll(indexKeys.ids());
        if (new HashSet<>(ids).size() != ids.size()) {
            throw new IllegalArgumentException("app.crypto.id-card-key, app.crypto.id-card-index-key and the retired"
                    + " keys must all be different keys");
        }
        log.info("ID_CARD_KEYS encryption active={} retired={} index active={} retired={}",
                encryptionKeys.active().id(), encryptionKeys.retiredIds(),
                indexKeys.active().id(), indexKeys.retiredIds());
    }

    @Override
    public String encrypt(String plaintext) {
        try {
            byte[] iv = new byte[GCM_IV_LENGTH_BYTES];
            secureRandom.nextBytes(iv);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, encryptionKeys.active().spec(), new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

            byte[] ivAndCiphertext = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, ivAndCiphertext, 0, iv.length);
            System.arraycopy(encrypted, 0, ivAndCiphertext, iv.length, encrypted.length);

            return ciphertextPrefix() + Base64.getEncoder().encodeToString(ivAndCiphertext);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to encrypt value", e);
        }
    }

    @Override
    public String decrypt(String ciphertext) {
        int nameEnd = ciphertext.lastIndexOf(SEPARATOR) + 1;
        if (nameEnd == 0) {
            return decryptUntagged(ciphertext);
        }
        String prefix = ciphertext.substring(0, nameEnd);
        for (CryptoKeyRing.Key key : encryptionKeys.all()) {
            if (prefix.equals(prefixOf(key))) {
                return open(key, ciphertext.substring(nameEnd));
            }
        }
        throw new UnreadableCiphertextException("The key of a stored value is not configured");
    }

    /** A value that names no key: the authentication tag of AES-GCM tells which key wrote it. */
    private String decryptUntagged(String ciphertext) {
        UnreadableCiphertextException last = null;
        for (CryptoKeyRing.Key key : encryptionKeys.all()) {
            try {
                return open(key, ciphertext);
            } catch (UnreadableCiphertextException e) {
                last = e;
            }
        }
        throw new UnreadableCiphertextException("No configured key reads a stored value that names none", last);
    }

    private static String open(CryptoKeyRing.Key key, String base64) {
        try {
            byte[] ivAndCiphertext = Base64.getDecoder().decode(base64);
            if (ivAndCiphertext.length < GCM_IV_LENGTH_BYTES + GCM_TAG_LENGTH_BITS / Byte.SIZE) {
                throw new UnreadableCiphertextException("A stored value is too short");
            }
            byte[] iv = Arrays.copyOf(ivAndCiphertext, GCM_IV_LENGTH_BYTES);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key.spec(), new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv));
            byte[] decrypted = cipher.doFinal(ivAndCiphertext, GCM_IV_LENGTH_BYTES,
                    ivAndCiphertext.length - GCM_IV_LENGTH_BYTES);

            return new String(decrypted, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            // Without its cause: the decoder's message quotes a character of the value, and a failed request is logged
            throw new UnreadableCiphertextException("A stored value is not base64");
        } catch (GeneralSecurityException e) {
            throw new UnreadableCiphertextException("A stored value does not open under its key", e);
        }
    }

    @Override
    public String blindIndex(String value) {
        return taggedIndex(indexKeys.active(), value);
    }

    @Override
    public List<String> blindIndexForms(String value) {
        List<String> forms = new ArrayList<>();
        for (CryptoKeyRing.Key key : indexKeys.all()) {
            forms.add(taggedIndex(key, value));
        }
        for (CryptoKeyRing.Key key : indexKeys.all()) {
            forms.add(HexFormat.of().formatHex(hmac(key, value)));
        }
        return List.copyOf(forms);
    }

    private static String taggedIndex(CryptoKeyRing.Key key, String value) {
        return prefixOf(key) + Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(key, value));
    }

    private static byte[] hmac(CryptoKeyRing.Key key, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key.spec());
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to compute blind index", e);
        }
    }

    @Override
    public String ciphertextPrefix() {
        return prefixOf(encryptionKeys.active());
    }

    @Override
    public String blindIndexPrefix() {
        return prefixOf(indexKeys.active());
    }

    private static String prefixOf(CryptoKeyRing.Key key) {
        return VERSION + SEPARATOR + key.id() + SEPARATOR;
    }
}
