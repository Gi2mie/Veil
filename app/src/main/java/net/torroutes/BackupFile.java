package net.torroutes;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONException;

/** Version 1 fixes the KDF cost. No untrusted parameters are passed to the KDF. */
final class BackupFile {
    private static final byte[] MAGIC = {'V', 'E', 'I', 'L', 'B', 'K', 'P', 1};
    private static final int SALT = 16, NONCE = 12, TAG = 16;
    private static final int HEADER = MAGIC.length + SALT + NONCE;
    static final int OVERHEAD = HEADER + TAG;
    static final int MIN_PASSWORD = 10;

    private BackupFile() {}

    static boolean encrypted(byte[] file) {
        if (file.length < MAGIC.length) return false;
        for (int i = 0; i < MAGIC.length; i++) if (file[i] != MAGIC[i]) return false;
        return true;
    }

    static byte[] save(SettingsBackup settings, boolean includeBridges, char[] password)
            throws GeneralSecurityException, JSONException {
        if (password == null) {
            if (includeBridges) throw new GeneralSecurityException("Private profiles require encryption");
            return settings.encode(false);
        }
        if (password.length < MIN_PASSWORD) throw new GeneralSecurityException("Password too short");
        byte[] header = new byte[HEADER];
        new SecureRandom().nextBytes(header);
        System.arraycopy(MAGIC, 0, header, 0, MAGIC.length);
        byte[] plain = settings.encode(includeBridges);
        try {
            Cipher cipher = cipher(Cipher.ENCRYPT_MODE, header, password);
            byte[] file = Arrays.copyOf(header, plain.length + OVERHEAD);
            cipher.doFinal(plain, 0, plain.length, file, HEADER);
            return file;
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
    }

    static SettingsBackup unlock(byte[] file, char[] password)
            throws GeneralSecurityException, IOException, JSONException {
        if (!encrypted(file) || file.length <= OVERHEAD || file.length > SettingsBackup.MAX_BYTES + OVERHEAD) {
            throw new GeneralSecurityException("Invalid backup envelope");
        }
        Cipher cipher = cipher(Cipher.DECRYPT_MODE, file, password);
        byte[] plain = cipher.doFinal(file, HEADER, file.length - HEADER);
        try {
            return SettingsBackup.parse(plain);
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
    }

    private static Cipher cipher(int mode, byte[] file, char[] password) throws GeneralSecurityException {
        byte[] salt = Arrays.copyOfRange(file, MAGIC.length, MAGIC.length + SALT);
        PBEKeySpec spec = new PBEKeySpec(password, salt, 600_000, 256);
        byte[] key = null;
        try {
            key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(TAG * 8, file, MAGIC.length + SALT, NONCE));
            cipher.updateAAD(file, 0, HEADER);
            return cipher;
        } finally {
            spec.clearPassword();
            if (key != null) Arrays.fill(key, (byte) 0);
        }
    }
}
