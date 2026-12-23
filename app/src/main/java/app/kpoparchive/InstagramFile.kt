package app.kpoparchive

import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File

/** Check the actual bytes before creating a MediaStore or SAF entry. */
internal object InstagramFile {
    fun verify(file: File, item: ImageEntity): String {
        if (item.mediaType == "IMAGE") {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            checkDimensions(item, bounds.outWidth, bounds.outHeight)
            return when (bounds.outMimeType) {
                "image/jpeg" -> "jpg"
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/avif" -> "avif"
                else -> throw ExtractionException("Unrecognized Instagram image format.")
            }
        }

        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            val tracks = (0 until extractor.trackCount).map(extractor::getTrackFormat)
            val video = tracks.firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
                ?: throw ExtractionException("Instagram returned no video track.")
            checkDimensions(item, video.getInteger(MediaFormat.KEY_WIDTH), video.getInteger(MediaFormat.KEY_HEIGHT))
            if (item.expectsAudio && tracks.none { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }) {
                throw ExtractionException("The Instagram video is missing its audio track.")
            }
            return "mp4"
        } finally {
            extractor.release()
        }
    }

    internal fun checkDimensions(item: ImageEntity, width: Int, height: Int) {
        if (width <= 0 || height <= 0) throw ExtractionException("Unreadable Instagram media.")
        if (width < item.expectedWidth || height < item.expectedHeight) {
            throw ExtractionException("Instagram returned ${width}×${height} instead of ${item.expectedWidth}×${item.expectedHeight}. File skipped.")
        }
    }
}
