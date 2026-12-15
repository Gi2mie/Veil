package net.torroutes;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONException;

/** Named snapshots belong to this installation. Only labels are kept in the clear. */
final class LocalProfiles {
    private static final String ALIAS = "veil.local.profiles.v1";
    private final SharedPreferences store;

    LocalProfiles(Context context) {
        store = context.getSharedPreferences("connection_profiles", Context.MODE_PRIVATE);
    }

    Set<String> names() { return new TreeSet<>(store.getAll().keySet()); }

    static boolean valid(String name) {
        return !name.isEmpty() && name.length() <= 40 && name.equals(name.trim())
                && !name.matches("(?s).*[\\p{Cc}\\p{Cf}].*");
    }

    private static synchronized SecretKey key(boolean create) throws GeneralSecurityException, IOException {
        KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        SecretKey current = (SecretKey)keys.getKey(ALIAS, null);
        if (current != null) return current;
        if (!create) throw new GeneralSecurityException("Missing profile key");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return generator.generateKey();
    }

    static byte[] seal(SecretKey key, String name, SettingsBackup snapshot)
            throws GeneralSecurityException, JSONException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        cipher.updateAAD(name.getBytes(StandardCharsets.UTF_8));
        byte[] nonce = cipher.getIV();
        if (nonce.length != 12) throw new GeneralSecurityException("Invalid nonce size");
        byte[] plain = snapshot.encode(true);
        try {
            byte[] encrypted = cipher.doFinal(plain);
            byte[] output = Arrays.copyOf(nonce, 12 + encrypted.length);
            System.arraycopy(encrypted, 0, output, 12, encrypted.length);
            return output;
        } finally { Arrays.fill(plain, (byte)0); }
    }

    static SettingsBackup open(SecretKey key, String name, byte[] encoded)
            throws GeneralSecurityException, IOException, JSONException {
        if (encoded.length <= 28 || encoded.length > SettingsBackup.MAX_BYTES + 28)
            throw new IOException("Invalid profile");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, encoded, 0, 12));
        cipher.updateAAD(name.getBytes(StandardCharsets.UTF_8));
        byte[] plain = cipher.doFinal(encoded, 12, encoded.length - 12);
        try {
            SettingsBackup result = SettingsBackup.parse(plain);
            if (result.bridges == null) throw new IOException("Incomplete profile");
            return result;
        } finally { Arrays.fill(plain, (byte)0); }
    }

    void save(String name, SettingsBackup data) throws GeneralSecurityException, IOException, JSONException {
        if (!valid(name)) throw new IOException("Invalid profile name");
        byte[] sealed = seal(key(true), name, data);
        if (!store.edit().putString(name, Base64.encodeToString(sealed, Base64.NO_WRAP)).commit())
            throw new IOException("Profile write failed");
    }

    SettingsBackup read(String name) throws IOException, GeneralSecurityException, JSONException {
        return open(key(false), name, Base64.decode(store.getString(name, ""), Base64.NO_WRAP));
    }

    void delete(String name) throws IOException {
        if (!store.edit().remove(name).commit()) throw new IOException("Profile removal failed");
    }
}
