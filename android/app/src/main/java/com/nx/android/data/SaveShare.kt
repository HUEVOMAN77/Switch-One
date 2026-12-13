package com.nx.android.data

import android.content.Context
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.core.content.FileProvider
import java.io.File

/**
 * Where the save packages go and how one is sent to another app.
 *
 * The packages live in the download folder: a place the player can open in any file manager, that a chat app
 * can attach a file from, and that survives the app being uninstalled. When that folder cannot be written, the
 * app's own external files folder takes the packages.
 */
object SaveShare {

    /** the folder the packages go to, inside the download folder */
    const val DIR = "nx2android"

    /** where the packages go */
    fun packagesDir(context: Context): File {
        val dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val dir = File(dl, DIR)
        if (dir.isDirectory || dir.mkdirs()) return dir
        return File(context.getExternalFilesDir(null), DIR)
    }

    /** the URI a share hands out (a file:// URI is refused by Android since 7, so it goes through the provider) */
    fun uri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    /**
     * The share of one package. The ClipData carries the same URI: several
     * receivers (and EMUI's chooser) only honour the read grant that travels
     * in the clip, and without it the shared zip arrives unreadable or the
     * chooser does not open at all.
     */
    fun intent(context: Context, file: File): Intent {
        val uri = uri(context, file)
        // setClipData returns Unit, so the intent is built in apply, not chained.
        return Intent(Intent.ACTION_SEND).apply {
            setType("application/zip")
            putExtra(Intent.EXTRA_STREAM, uri)
            setClipData(ClipData.newRawUri(file.name, uri))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** The chooser for one package, with the read grant on the chooser too. */
    fun chooser(context: Context, file: File, title: String): Intent =
        Intent.createChooser(intent(context, file), title)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    /** the share of one text file (a game's log): a file as well, so a long log arrives whole */
    fun textIntent(context: Context, file: File): Intent {
        val uri = uri(context, file)
        // Same ClipData grant as intent(): EMUI's chooser honours the clip.
        return Intent(Intent.ACTION_SEND).apply {
            setType("text/plain")
            putExtra(Intent.EXTRA_STREAM, uri)
            setClipData(ClipData.newRawUri(file.name, uri))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
