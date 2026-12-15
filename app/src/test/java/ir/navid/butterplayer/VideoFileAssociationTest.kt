package ir.navid.butterplayer

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoFileAssociationTest {
    @Test
    fun nonViewActionsAreIgnored() {
        assertEquals(VideoShareTarget.Ignore, resolveVideoShareTarget(Intent.ACTION_MAIN, null, null))
        assertEquals(VideoShareTarget.Ignore, resolveVideoShareTarget(Intent.ACTION_SEND, null, null))
        assertEquals(VideoShareTarget.Ignore, resolveVideoShareTarget(null, null, null))
    }

    @Test
    fun viewWithoutDataIsIgnored() {
        assertEquals(VideoShareTarget.Ignore, resolveVideoShareTarget(Intent.ACTION_VIEW, null, null))
    }

    @Test
    fun contentUriWithVideoTypeOpens() {
        val target = resolveVideoShareTarget(
            Intent.ACTION_VIEW,
            "content://media/external/video/media/42",
            "video/mp4",
        )
        assertEquals(VideoShareTarget.Open("content://media/external/video/media/42"), target)
    }

    @Test
    fun fileUriWithoutTypeOpens() {
        val target = resolveVideoShareTarget(Intent.ACTION_VIEW, "file:///sdcard/Movies/movie.mp4", null)
        assertEquals(VideoShareTarget.Open("file:///sdcard/Movies/movie.mp4"), target)
    }

    @Test
    fun wildcardVideoTypeOpens() {
        val target = resolveVideoShareTarget(
            Intent.ACTION_VIEW,
            "content://com.example.provider/files/a.mkv",
            "video/*",
        )
        assertEquals(VideoShareTarget.Open("content://com.example.provider/files/a.mkv"), target)
    }

    @Test
    fun matroskaAndContainerTypesOpenWhenASenderUsesThem() {
        listOf("application/x-matroska", "application/x-matroska-3d", "application/mp4", "application/octet-stream")
            .forEach { mimeType ->
                val target = resolveVideoShareTarget(Intent.ACTION_VIEW, "content://com.example.provider/files/a", mimeType)
                assertEquals("type $mimeType", VideoShareTarget.Open("content://com.example.provider/files/a"), target)
            }
    }

    @Test
    fun nonVideoDeclaredTypesAreRejected() {
        listOf("image/png", "image/*", "audio/mpeg", "text/plain", "application/pdf").forEach { mimeType ->
            val target = resolveVideoShareTarget(Intent.ACTION_VIEW, "content://com.example.provider/files/a", mimeType)
            assertEquals(
                "type $mimeType",
                VideoShareTarget.Unsupported(SHARE_NOT_VIDEO_MESSAGE),
                target,
            )
        }
    }

    @Test
    fun remoteSchemesAreRejected() {
        val target = resolveVideoShareTarget(
            Intent.ACTION_VIEW,
            "https://example.com/movie.mp4",
            "video/mp4",
        )
        assertEquals(VideoShareTarget.Unsupported(SHARE_NOT_LOCAL_MESSAGE), target)
    }

    @Test
    fun unrecognizedSchemeIsRejected() {
        val target = resolveVideoShareTarget(Intent.ACTION_VIEW, "ftp://example.com/movie.mp4", "video/mp4")
        assertEquals(VideoShareTarget.Unsupported(SHARE_NOT_LOCAL_MESSAGE), target)
    }
}
