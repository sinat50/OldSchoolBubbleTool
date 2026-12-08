package com.sinat.osrsbubbletool

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import java.lang.ref.WeakReference

// Bubble Sync's "Import file": the phone's file chooser, for the file the Bubble Tool Sync plugin exports
// (account-<name>.txt, the same text as its QR code). The account is saved here. Opened from the bubble, the bubble
// brings the Bubble Sync window back when this closes; from the app's main screen, that screen is simply back in front.
// A file that can't be read leaves a message for the Bubble Sync page (AccountSync.notice).
class SyncFileActivity : Activity() {

    companion object {
        private const val REQUEST_OPEN = 1
        private const val MAX_FILE_BYTES = 10_000   // the plugin's file is about 600 letters

        // This screen as it is now (it's rebuilt when the phone turns), for the file's reading thread to report back to.
        // Only touched on the main thread; a weak link, so a closed screen isn't kept in memory.
        private var showing: WeakReference<SyncFileActivity>? = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showing = WeakReference(this)
        // rebuilt (the phone turned): the chooser is already up, or the picked file is still being read
        if (savedInstanceState != null) return
        val ask = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            // a .txt file, which some phones label as plain text and some as nothing at all
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/*", "application/octet-stream"))
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(ask, REQUEST_OPEN)
        } catch (_: Exception) {
            AccountSync.notice = "This phone has no file chooser. Use Scan or Paste code instead."
            finish()
        }
    }

    @Deprecated("Needed for the file chooser")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data.takeIf { resultCode == RESULT_OK }
        if (uri == null) { finish(); return }
        // A small file, but one picked from Google Drive (or another online place) may be downloaded first, so it's
        // read on a thread of its own: the screen would freeze while it waited. This see-through screen stays open
        // until it's read (and is closed then, even if the phone turned and rebuilt it meanwhile).
        val resolver = applicationContext.contentResolver
        Thread {
            val text = try {
                resolver.openInputStream(uri)?.use { input ->
                    val bytes = input.readBytesUpTo(MAX_FILE_BYTES + 1)
                    if (bytes.size > MAX_FILE_BYTES) null else bytes.toString(Charsets.UTF_8)
                }
            } catch (_: Exception) { null }
            Handler(Looper.getMainLooper()).post {
                // left with Back before the file was read: nothing is saved
                val screen = showing?.get()
                if (screen == null || screen.isFinishing || screen.isDestroyed) return@post
                screen.useFile(text)
            }
        }.start()
    }

    // Saves the account from the file's text (null: it couldn't be read), then closes
    private fun useFile(text: String?) {
        if (text == null) {
            AccountSync.notice = "That file couldn't be read. Pick the account-….txt file the plugin exported."
        } else {
            try {
                SyncScreens.save(this, text)
            } catch (e: SyncCode.BadCode) {
                AccountSync.notice = e.message
            }
        }
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (showing?.get() === this) showing = null
        // closed (picked a file or not): bring the bubble's Bubble Sync window back, if that's where this came from
        SyncScreens.closing(this)
    }
}

// Reads at most max bytes (InputStream.readNBytes needs Android 13). Outside the screen, so the reading thread doesn't
// keep a closed screen in memory.
private fun java.io.InputStream.readBytesUpTo(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(4096)
    while (out.size() < max) {
        val n = read(buffer, 0, minOf(buffer.size, max - out.size()))
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}
