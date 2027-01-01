package net.torroutes;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/** Only the verified APK can be shared with the installer, via a temporary read grant. */
public final class UpdateProvider extends ContentProvider {
    static final String TYPE = "application/vnd.android.package-archive";

    static File file(Context context) { return new File(context.getCacheDir(), "Veil-update.apk"); }

    static Uri uri(Context context) {
        return Uri.parse("content://" + context.getPackageName() + ".updates/Veil-update.apk");
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri target) { return uri(getContext()).equals(target) ? TYPE : null; }

    @Override public ParcelFileDescriptor openFile(Uri target, String mode) throws FileNotFoundException {
        if (getType(target) == null || !"r".equals(mode)) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(file(getContext()), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri target, String[] projection, String selection, String[] args, String sort) {
        if (getType(target) == null) return null;
        File apk = file(getContext());
        String[] columns = projection == null
                ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
        MatrixCursor result = new MatrixCursor(columns, 1);
        MatrixCursor.RowBuilder row = result.newRow();
        for (String column : columns) {
            if (OpenableColumns.DISPLAY_NAME.equals(column)) row.add(apk.getName());
            else if (OpenableColumns.SIZE.equals(column)) row.add(apk.length());
            else row.add(null);
        }
        return result;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String where, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String where, String[] args) {
        throw new UnsupportedOperationException();
    }
}
