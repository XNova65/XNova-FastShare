package com.fastshare.android;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.provider.OpenableColumns;
import java.io.IOException;
import java.io.OutputStream;

/**
 * A stand-in for a cloud app such as Jio Cloud, in a process of its own. It says its file is SIZE bytes, sends the first
 * 64 KB, then stops (its process ends) while the reader still waits for the rest. "/query" stops it half a second after
 * it hands back the file's details instead, and "whole.bin" is sent in full by an app that stays up. Java, not Kotlin: its process has only the test APK, without Kotlin's library.
 */
public class StoppingCloudProvider extends ContentProvider {
    public static final long SIZE = 4L * 1024 * 1024;

    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri uri) { return "application/octet-stream"; }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        if ("query".equals(uri.getLastPathSegment())) stopAfter(500);
        MatrixCursor cursor = new MatrixCursor(new String[] { OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE });
        cursor.addRow(new Object[] { "cloud.bin", SIZE });
        return cursor;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws java.io.FileNotFoundException {
        final ParcelFileDescriptor[] pipe;
        try { pipe = ParcelFileDescriptor.createPipe(); } catch (IOException e) { throw new java.io.FileNotFoundException(e.getMessage()); }
        final boolean whole = "whole.bin".equals(uri.getLastPathSegment());
        new Thread(() -> {
            try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) {
                if (whole) {
                    // A cloud app that stays up: the whole file, in pieces.
                    byte[] piece = new byte[64 * 1024];
                    for (long sent = 0; sent < SIZE; sent += piece.length) out.write(piece);
                    return;
                }
                out.write(new byte[64 * 1024]);
                out.flush();
                Thread.sleep(700);
            } catch (Exception ignored) { }
            if (!whole) Process.killProcess(Process.myPid());
        }).start();
        return pipe[0];
    }

    private static void stopAfter(long ms) {
        new Thread(() -> {
            try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
            Process.killProcess(Process.myPid());
        }).start();
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] args) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { return 0; }
}
