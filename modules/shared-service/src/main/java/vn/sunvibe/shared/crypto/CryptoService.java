package vn.sunvibe.shared.crypto;

import java.util.List;

/**
 * Encrypts/decrypts a single sensitive string field at rest, and computes
 * a deterministic "blind index" for exact-match lookups against encrypted
 * data (since randomized encryption can't be compared or uniquely
 * constrained directly in SQL).
 * <p>
 * Every value names the key it was written with, so the keys can be rotated
 * (scripts/ops/README.md section 15): the active keys write, the retired ones
 * only read.
 */
public interface CryptoService {

    /** Encrypts {@code plaintext} under the active key; the result is different every call. */
    String encrypt(String plaintext);

    /**
     * Decrypts a value previously returned by {@link #encrypt(String)}, also one of a retired key or one from before
     * values named their key.
     *
     * @throws UnreadableCiphertextException if no configured key reads it
     */
    String decrypt(String ciphertext);

    /**
     * Deterministic, keyed (HMAC) hash of {@code value} under the active index key, at most 64 characters.
     * Safe to store alongside the encrypted value and index/compare on,
     * without exposing the plaintext or being practically precomputable
     * the way an unkeyed hash of a small keyspace (e.g. ID card numbers)
     * would be.
     */
    String blindIndex(String value);

    /**
     * Every form in which the hash of {@code value} may be stored: under the active index key, first, under each
     * retired one, and as it was before hashes named their key. A lookup compares with all of them.
     */
    List<String> blindIndexForms(String value);

    /** What every value {@link #encrypt(String)} returns starts with: a stored value without it is under another key. */
    String ciphertextPrefix();

    /** What every value {@link #blindIndex(String)} returns starts with. */
    String blindIndexPrefix();
}
