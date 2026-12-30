package com.suyi.fit.data.video

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Publish only complete recordings. The original stays available for private report replay. */
internal suspend fun exportOriginal(resolver: ContentResolver, source: Uri, destination: Uri?) =
    withContext(Dispatchers.IO) {
        require(source != destination)
        if (destination != null) {
            copyVideo(resolver, source, destination)
        } else {
            check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && source.scheme == "file")
            val media = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "Fit_${System.currentTimeMillis()}.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Fit")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val pending = checkNotNull(resolver.insert(media, values))
            try {
                copyVideo(resolver, source, pending)
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                check(resolver.update(pending, values, null, null) > 0)
            } catch (e: Throwable) {
                runCatching { resolver.delete(pending, null, null) }
                throw e
            }
        }
    }

private fun copyVideo(resolver: ContentResolver, source: Uri, target: Uri) {
    checkNotNull(resolver.openInputStream(source)).use { input ->
        checkNotNull(resolver.openOutputStream(target, "wt")).use { output ->
            check(input.copyTo(output, 64 * 1024) > 0)
        }
    }
}
