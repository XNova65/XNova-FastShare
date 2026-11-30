package com.fastshare.android.model

import java.util.Locale

/**
 * Sizes and speeds in one unit: 1 MB = 1,000,000 bytes, as Android, Quick Share and the speed (MB/s) use. Mixing in
 * 1,048,576-byte megabytes made a 1.05 GB file read "1000 MB" next to a speed that didn't add up. The PC uses the same
 * rules (MainWindow.FormatBytes).
 */
object Sizes {
    /** "999 B", "1.5 KB", "125.8 MB", "1.05 GB", "12.3 GB". */
    fun format(bytes: Long): String = when {
        bytes < 1_000 -> "$bytes B"
        // Each limit is where rounding would show the next unit ("1000.0 KB"), so the unit is picked after rounding.
        bytes < 999_950 -> String.format(Locale.US, "%.1f KB", bytes / 1e3)
        bytes < 999_950_000 -> String.format(Locale.US, "%.1f MB", bytes / 1e6)
        bytes < 9_995_000_000 -> String.format(Locale.US, "%.2f GB", bytes / 1e9)
        bytes < 999_950_000_000 -> String.format(Locale.US, "%.1f GB", bytes / 1e9)
        else -> String.format(Locale.US, "%.2f TB", bytes / 1e12)
    }

    /**
     * The average speed shown with the size and time, so that size / time = average. A fresh transfer counts the whole
     * file (the first progress report comes after the first piece); a resumed one counts only the bytes that moved.
     */
    fun averageMegabytesPerSecond(totalBytes: Long, movedBytes: Long, seconds: Double): Double {
        if (seconds <= 0) return 0.0
        val counted = if (totalBytes > 0 && movedBytes >= totalBytes * 0.98) totalBytes else movedBytes
        return counted / 1e6 / seconds
    }
}
