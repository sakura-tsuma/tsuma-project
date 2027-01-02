package id.tsuma.assistant2;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.UnrecoverableKeyException;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Penyimpanan kata sandi akun: AES-256-GCM dengan kunci di Android Keystore.
 * Yang disimpan di SharedPreferences terpisah ("tsuma2_secret") hanya IV +
 * ciphertext (Base64); kata sandi plaintext tidak pernah ditulis ke prefs,
 * log, atau tempat lain oleh class ini.
 *
 * Perilaku gagal (jujur, tanpa fallback plaintext diam-diam):
 * - savePassword mengembalikan false bila Keystore/enkripsi/commit gagal,
 *   dan kata sandi lama yang sudah tertanam tidak ditimpa. Call site lama
 *   yang mengabaikan nilai balik tetap ter-compile; UI sebaiknya memeriksa
 *   nilai balik (atau lastError()) sebelum menyatakan "sudah tertanam".
 * - Bila kunci lama permanen tidak valid (mis. kunci layar berubah),
 *   ciphertext lama memang tidak bisa dipulihkan: savePassword membuang
 *   kunci mati itu, membuat kunci baru, dan mencoba sekali lagi.
 * - password() mengembalikan "" bila belum tertanam atau dekripsi gagal.
 *   Bila kegagalannya permanen (kunci hilang/tidak valid), sisa ciphertext
 *   dibersihkan supaya hasPassword() tidak berbohong.
 * - masked() selalu jumlah bulatan tetap; tidak membocorkan isi maupun
 *   panjang kata sandi.
 *
 * Aman dipanggil dari thread mana pun (kunci statis bersama).
 */
public final class SecretStore {

    private static final String PREFS_NAME = "tsuma2_secret";
    private static final String KEY_ALIAS = "tsuma2_password_key";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;
    private static final String MASK = "••••••••";

    private static final Object LOCK = new Object();

    private final SharedPreferences prefs;

    public SecretStore(Context context) {
        Context app = context.getApplicationContext();
        this.prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** True hanya bila ciphertext benar-benar bisa didekripsi sekarang. */
    public boolean hasPassword() {
        synchronized (LOCK) {
            if (storedIv() == null || storedCiphertext() == null) return false;
            return !password().isEmpty();
        }
    }

    /** Indikator tertanam tanpa membocorkan isi/panjang; "" bila belum ada. */
    public String masked() {
        return hasPassword() ? MASK : "";
    }

    /**
     * Tanam/ganti kata sandi. Mengembalikan true hanya bila terenkripsi dan
     * tersimpan (commit). Kata sandi kosong/null ditolak (false) dan tidak
     * mengubah simpanan lama.
     */
    public boolean savePassword(String password) {
        if (password == null || password.isEmpty()) {
            recordError("empty");
            return false;
        }
        synchronized (LOCK) {
            byte[] plain = password.getBytes(StandardCharsets.UTF_8);
            try {
                byte[][] encrypted = encrypt(plain);
                boolean ok = prefs.edit()
                        .putString("iv", Base64.encodeToString(encrypted[0], Base64.NO_WRAP))
                        .putString("ct", Base64.encodeToString(encrypted[1], Base64.NO_WRAP))
                        .remove("lastError")
                        .commit();
                if (!ok) recordError("commit-failed");
                return ok;
            } catch (Exception e) {
                recordError("encrypt-failed");
                return false;
            } finally {
                Arrays.fill(plain, (byte) 0);
            }
        }
    }

    /**
     * Kata sandi tertanam, atau "" bila belum ada/gagal didekripsi.
     * Tidak pernah menulis apa pun ke log.
     */
    public String password() {
        synchronized (LOCK) {
            String ivB64 = storedIv();
            String ctB64 = storedCiphertext();
            if (ivB64 == null || ctB64 == null) return "";
            byte[] plain = null;
            try {
                SecretKey key = existingKey();
                if (key == null) {
                    // Ciphertext tanpa kunci tidak akan pernah terbaca.
                    clearStoredLocked();
                    recordError("key-missing");
                    return "";
                }
                Cipher cipher = Cipher.getInstance(TRANSFORMATION);
                cipher.init(Cipher.DECRYPT_MODE, key,
                        new GCMParameterSpec(GCM_TAG_BITS, Base64.decode(ivB64, Base64.NO_WRAP)));
                plain = cipher.doFinal(Base64.decode(ctB64, Base64.NO_WRAP));
                return new String(plain, StandardCharsets.UTF_8);
            } catch (KeyPermanentlyInvalidatedException | UnrecoverableKeyException e) {
                clearStoredLocked();
                deleteKeyLocked();
                recordError("key-invalidated");
                return "";
            } catch (Exception e) {
                recordError("decrypt-failed");
                return "";
            } finally {
                if (plain != null) Arrays.fill(plain, (byte) 0);
            }
        }
    }

    /**
     * Hapus ciphertext dan kunci Keystore. Mengembalikan true bila simpanan
     * benar-benar kosong sesudahnya.
     */
    public boolean clearPassword() {
        synchronized (LOCK) {
            boolean cleared = clearStoredLocked();
            if (!cleared) return false;
            deleteKeyLocked();
            return storedCiphertext() == null;
        }
    }

    /**
     * Kode kegagalan terakhir ("empty", "encrypt-failed", "commit-failed",
     * "key-missing", "key-invalidated", "decrypt-failed") atau "" bila
     * operasi terakhir berhasil. Tidak mengandung data sensitif.
     */
    public String lastError() {
        String e = prefs.getString("lastError", "");
        return e == null ? "" : e;
    }

    // ------------------------------------------------------------------
    // Internal
    // ------------------------------------------------------------------

    private String storedIv() {
        String v = prefs.getString("iv", null);
        return v == null || v.isEmpty() ? null : v;
    }

    private String storedCiphertext() {
        String v = prefs.getString("ct", null);
        return v == null || v.isEmpty() ? null : v;
    }

    private void recordError(String code) {
        prefs.edit().putString("lastError", code).apply();
    }

    private boolean clearStoredLocked() {
        return prefs.edit().remove("iv").remove("ct").commit();
    }

    private static KeyStore keyStore() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        return ks;
    }

    private SecretKey existingKey() throws Exception {
        KeyStore.Entry entry = keyStore().getEntry(KEY_ALIAS, null);
        if (entry instanceof KeyStore.SecretKeyEntry) {
            return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
        }
        return null;
    }

    private SecretKey getOrCreateKey() throws Exception {
        SecretKey existing = existingKey();
        if (existing != null) return existing;
        KeyGenerator generator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build());
        return generator.generateKey();
    }

    private void deleteKeyLocked() {
        try {
            KeyStore ks = keyStore();
            if (ks.containsAlias(KEY_ALIAS)) ks.deleteEntry(KEY_ALIAS);
        } catch (Exception ignored) {
            // Ciphertext sudah dihapus; kunci yatim tanpa ciphertext tidak
            // membocorkan apa pun dan akan dipakai ulang/diganti saat tanam.
        }
    }

    /** Mengembalikan {iv, ciphertext}. Mencoba sekali lagi dengan kunci baru
     *  bila kunci lama permanen tidak valid. */
    private byte[][] encrypt(byte[] plain) throws Exception {
        try {
            return encryptWith(getOrCreateKey(), plain);
        } catch (KeyPermanentlyInvalidatedException e) {
            deleteKeyLocked();
            return encryptWith(getOrCreateKey(), plain);
        }
    }

    private static byte[][] encryptWith(SecretKey key, byte[] plain) throws Exception {
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, key);
        byte[] iv = cipher.getIV();
        byte[] ct = cipher.doFinal(plain);
        return new byte[][]{iv, ct};
    }
}
