package net.torroutes;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;

/** One foreground-initiated download per process. No activity retained across rotations. */
final class UpdateDownload {
    static volatile UpdateDownload current;
    final ReleaseCheck release;
    volatile int percent;
    volatile int error;
    volatile boolean ready;
    boolean prompted;

    private UpdateDownload(ReleaseCheck release) { this.release = release; }

    static synchronized void start(Context context, ReleaseCheck release) {
        if (current != null && !current.ready && current.error == 0) return;
        UpdateDownload job = new UpdateDownload(release);
        current = job;
        boolean viaTor = Traffic.running;
        Context app = context.getApplicationContext();
        new Thread(() -> job.run(app, viaTor), "veil-update").start();
    }

    private void run(Context context, boolean viaTor) {
        File temp = null;
        try {
            temp = File.createTempFile("Veil-part", ".apk", context.getCacheDir());
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            try (DigestOutputStream out = new DigestOutputStream(new FileOutputStream(temp), hash) {
                private long count;
                @Override public void write(byte[] bytes, int offset, int length) throws IOException {
                    if (viaTor != Traffic.running) throw new IOException("VPN changed");
                    super.write(bytes, offset, length);
                    count += length;
                    percent = (int) (100 * count / release.apkSize);
                }
            }) {
                release.download(viaTor, out);
            }
            StringBuilder digest = new StringBuilder("sha256:");
            for (byte b : hash.digest()) digest.append(String.format(Locale.ROOT, "%02x", b & 255));
            PackageManager pm = context.getPackageManager();
            int flags = PackageManager.GET_SIGNING_CERTIFICATES;
            PackageInfo installed = pm.getPackageInfo(context.getPackageName(), flags);
            PackageInfo apk = pm.getPackageArchiveInfo(temp.getAbsolutePath(), flags);
            if ((!release.digest.isEmpty() && !release.digest.equalsIgnoreCase(digest.toString()))
                    || !compatible(installed, apk, release.version)) {
                error = R.string.update_incompatible;
                return;
            }
            if (!temp.renameTo(UpdateProvider.file(context))) throw new IOException("Cannot save APK");
            ready = true;
        } catch (Exception e) {
            error = R.string.download_failed;
        } finally {
            if (temp != null) temp.delete();
        }
    }

    static boolean compatible(PackageInfo installed, PackageInfo apk, String tag) {
        return apk != null && installed.packageName.equals(apk.packageName)
                && apk.getLongVersionCode() > installed.getLongVersionCode()
                && tag.replaceFirst("^[vV]", "").equals(apk.versionName)
                && installed.signingInfo != null && apk.signingInfo != null
                && installed.signingInfo.getApkContentsSigners() != null
                && installed.signingInfo.getApkContentsSigners().length > 0
                && Arrays.equals(installed.signingInfo.getApkContentsSigners(), apk.signingInfo.getApkContentsSigners());
    }
}
