package vn.sunvibe.shared.crypto;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Values of several keys side by side (SV-223): a stored value names its key, a retired key still reads, and a number is
 * found under every form it may be stored in. The keys here are 32 equal bytes, so no literal looks like a secret.
 */
class AesGcmCryptoServiceKeyRotationTest {

    private static final String NUMBER = "123456789012";

    // NUMBER as the server stored it before values named their key: encryption with bytes of 1, index with bytes of 2
    private static final String UNTAGGED_NUMBER = "AAECAwQFBgcICQoLipSmEhXIMUHHWtb2C4JpyI/MNtyQ+Xy45hKotg==";
    private static final String UNTAGGED_HASH = "37996d2e80f225e20a3b03daeb3c6e9388351c19160e3f8a5f0b1c89bad62df5";

    // The same number and keys in the stored form of today. A change here makes stored data unreadable
    private static final String TAGGED_NUMBER = "v1.2bab4a31." + UNTAGGED_NUMBER;
    private static final String TAGGED_HASH = "v1.9cb4251e.N5ltLoDyJeIKOwPa6zxuk4g1HBkWDj-KXwscibrWLfU";

    private static String bytesOf(int value) {
        byte[] bytes = new byte[32];
        Arrays.fill(bytes, (byte) value);
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static AesGcmCryptoService service(int encryption, int index) {
        return new AesGcmCryptoService(bytesOf(encryption), bytesOf(index), "", "");
    }

    private static AesGcmCryptoService service(int encryption, int index, String retired, String retiredIndex) {
        return new AesGcmCryptoService(bytesOf(encryption), bytesOf(index), retired, retiredIndex);
    }

    @Test
    void encrypt_anyValue_namesTheActiveKey() {
        AesGcmCryptoService crypto = service(1, 2);

        String stored = crypto.encrypt(NUMBER);

        assertTrue(stored.startsWith("v1.2bab4a31."), "the stored value does not name its key");
        assertEquals("v1.2bab4a31.", crypto.ciphertextPrefix());
    }

    @Test
    void decrypt_storedFormOfToday_staysReadable() {
        assertEquals(NUMBER, service(1, 2).decrypt(TAGGED_NUMBER));
    }

    @Test
    void decrypt_valueOfARetiredKey_readsIt() {
        assertEquals(NUMBER, service(3, 2, bytesOf(4) + "," + bytesOf(1), "").decrypt(TAGGED_NUMBER));
    }

    @Test
    void decrypt_untaggedValueOfTheActiveKey_readsIt() {
        assertEquals(NUMBER, service(1, 2).decrypt(UNTAGGED_NUMBER));
    }

    @Test
    void decrypt_untaggedValueOfARetiredKey_readsIt() {
        assertEquals(NUMBER, service(3, 2, bytesOf(4) + "," + bytesOf(1), "").decrypt(UNTAGGED_NUMBER));
    }

    @Test
    void decrypt_keyNoLongerConfigured_unreadable() {
        AesGcmCryptoService crypto = service(3, 2);

        assertThrows(UnreadableCiphertextException.class, () -> crypto.decrypt(TAGGED_NUMBER));
        assertThrows(UnreadableCiphertextException.class, () -> crypto.decrypt(UNTAGGED_NUMBER));
    }

    /** The name decides: a value is never tried under a key it does not name. */
    @Test
    void decrypt_valueNamesAnotherConfiguredKey_unreadable() {
        AesGcmCryptoService crypto = service(3, 2, bytesOf(1), "");
        String misnamed = crypto.ciphertextPrefix() + UNTAGGED_NUMBER;

        assertThrows(UnreadableCiphertextException.class, () -> crypto.decrypt(misnamed));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ".", "v1.2bab4a31.", "v1.2bab4a31.AAEC", "v1.2bab4a31.***", "v2.2bab4a31.AAEC", "AAEC", "***"})
    void decrypt_malformedValue_unreadable(String stored) {
        assertThrows(UnreadableCiphertextException.class, () -> service(1, 2).decrypt(stored));
    }

    @Test
    void decrypt_changedValue_unreadableAndSaysNothingOfIt() {
        String changed = "v1.2bab4a31.AAECAwQFBgcICQoLipSmEhXIMUHHWtb2C4JpyI/MNtyQ+Xy45hKouw==";

        UnreadableCiphertextException refused =
                assertThrows(UnreadableCiphertextException.class, () -> service(1, 2).decrypt(changed));

        assertFalse(refused.getMessage().contains("AAECAwQF"), "the message repeats the stored value");
    }

    /** The decoder's own message quotes a character of what it was given, and a failed request is logged with its causes. */
    @Test
    void decrypt_notBase64_quotesNoCharacterOfTheValue() {
        for (String stored : List.of("v1.2bab4a31.AAEC<", "AAEC<")) {
            Throwable refused = assertThrows(UnreadableCiphertextException.class, () -> service(1, 2).decrypt(stored));
            for (Throwable cause = refused; cause != null; cause = cause.getCause()) {
                assertFalse(cause.getMessage().contains("character"), "the decoder's message is kept");
            }
        }
    }

    @Test
    void blindIndex_anyValue_namesTheActiveKeyAndFitsTheColumn() {
        AesGcmCryptoService crypto = service(1, 2);

        assertEquals(TAGGED_HASH, crypto.blindIndex(NUMBER));
        assertEquals("v1.9cb4251e.", crypto.blindIndexPrefix());
        // users.id_card_number_hash is VARCHAR(64)
        assertTrue(TAGGED_HASH.length() <= 64);
    }

    @Test
    void blindIndexForms_noRetiredKey_todaysFormAndTheUntaggedOne() {
        assertEquals(List.of(TAGGED_HASH, UNTAGGED_HASH), service(1, 2).blindIndexForms(NUMBER));
    }

    @Test
    void blindIndexForms_retiredKeys_everyFormOfEveryKey() {
        AesGcmCryptoService crypto = service(1, 5, "", bytesOf(6) + "," + bytesOf(2));

        List<String> forms = crypto.blindIndexForms(NUMBER);

        assertEquals(6, forms.stream().distinct().count());
        assertEquals(crypto.blindIndex(NUMBER), forms.getFirst());
        assertTrue(forms.containsAll(List.of(TAGGED_HASH, UNTAGGED_HASH)));
    }

    @Test
    void constructor_retiredListWithBlanks_ignoresThem() {
        assertEquals(NUMBER, service(3, 2, " " + bytesOf(1) + " , ", " ").decrypt(TAGGED_NUMBER));
    }

    @Test
    void constructor_retiredValueIsNoKey_refusedWithoutItsText() {
        IllegalArgumentException encryption = assertThrows(IllegalArgumentException.class,
                () -> service(1, 2, bytesOf(3) + ",<placeholder>", ""));
        IllegalArgumentException index = assertThrows(IllegalArgumentException.class,
                () -> service(1, 2, "", Base64.getEncoder().encodeToString(new byte[16])));

        assertTrue(encryption.getMessage().startsWith("app.crypto.id-card-retired-keys "));
        assertTrue(index.getMessage().startsWith("app.crypto.id-card-retired-index-keys "));
        // The decoder's own message quotes a character of what it was given
        assertNull(encryption.getCause());
        assertFalse(encryption.getMessage().contains("placeholder"));
    }

    @Test
    void constructor_oneKeyTwice_refused() {
        String one = bytesOf(1);
        String two = bytesOf(2);

        assertThrows(IllegalArgumentException.class, () -> service(1, 2, one, ""), "active and retired");
        assertThrows(IllegalArgumentException.class, () -> service(1, 2, "", two), "active and retired index");
        assertThrows(IllegalArgumentException.class, () -> service(1, 2, two, ""), "index key as a retired key");
        assertThrows(IllegalArgumentException.class, () -> service(1, 2, "", one), "encryption key as a retired index key");
        assertThrows(IllegalArgumentException.class, () -> service(3, 4, one + "," + one, ""), "retired twice");
    }
}
