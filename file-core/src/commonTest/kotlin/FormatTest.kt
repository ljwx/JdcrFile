import com.jdcr.jdcrfile.media.*
import kotlin.test.*

class FormatTest {
    @Test fun preserveProviderType() {
        assertEquals(MediaFormat("audio/ogg", JdcrMediaFileType.AUDIO), mediaFormat("a.mp4", "audio/ogg"))
        assertNull(mediaFormat("a.mp4", "text/plain"))
    }

    @Test fun fallback() {
        assertEquals("video/mp4", mediaFormat("a.VDAT", "application/octet-stream")?.mime)
        assertEquals("image/jpeg", mediaFormat("a.JPEG")?.mime)
        assertNull(mediaFormat("no_suffix"))
    }
}
