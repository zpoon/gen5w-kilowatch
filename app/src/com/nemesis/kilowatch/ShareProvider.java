package com.nemesis.kilowatch;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;

/**
 * Kilowatch's state for other apps on the head unit, such as ccNC (docs/integration.md):
 * content://com.nemesis.kilowatch.share/status, one row, columns api (int) and json (core/Shared).
 * Read only. Observers are told when something in it changed.
 */
public final class ShareProvider extends ContentProvider {
    static final Uri STATUS = Uri.parse("content://com.nemesis.kilowatch.share/status");

    @Override public boolean onCreate() { return true; }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        if (!"/status".equals(uri.getPath())) return null;
        MatrixCursor c = new MatrixCursor(new String[] { "api", "json" }, 1);
        c.addRow(new Object[] { com.nemesis.kilowatch.core.Shared.API, Share.latest(getContext()) });
        c.setNotificationUri(getContext().getContentResolver(), STATUS);
        return c;
    }

    @Override public String getType(Uri uri) { return "vnd.android.cursor.item/vnd.com.nemesis.kilowatch.status"; }
    @Override public Uri insert(Uri uri, ContentValues v) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }

    /** with every sample: tells observers if what they'd read changed */
    static void changed(Context c) {
        boolean now = Share.changed(c);
        if (now) c.getContentResolver().notifyChange(STATUS, null);
        CcncOffer.sampled(c, now);
    }
}
