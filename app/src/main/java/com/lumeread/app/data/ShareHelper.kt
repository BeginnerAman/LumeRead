package com.lumeread.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import com.lumeread.app.model.DocType
import java.io.File

/**
 * Shared safe file-sharing helper backed by FileProvider for local paths
 * and read-grant propagation for SAF content:// URIs.
 */
object ShareHelper {

    fun shareDocument(
        context: Context,
        uriString: String?,
        filePath: String?,
        title: String,
        type: DocType?
    ) {
        val shareUri: Uri? = runCatching {
            val f = filePath?.let { File(it) }?.takeIf { it.exists() && it.canRead() }
            if (f != null) {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
            } else {
                uriString?.let { Uri.parse(it) }
            }
        }.getOrNull()

        if (shareUri == null) {
            Toast.makeText(context, "Unable to share this file", Toast.LENGTH_SHORT).show()
            return
        }

        val mime = when (type) {
            DocType.PDF -> "application/pdf"
            DocType.MD -> "text/markdown"
            DocType.TXT -> "text/plain"
            DocType.ZIP -> "application/zip"
            null -> "*/*"
        }

        val intent = Intent(Intent.ACTION_SEND).apply {
            this.type = mime
            putExtra(Intent.EXTRA_STREAM, shareUri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            context.startActivity(Intent.createChooser(intent, "Share $title"))
        }.onFailure {
            Toast.makeText(context, "No app available to share this file", Toast.LENGTH_SHORT).show()
        }
    }
}
