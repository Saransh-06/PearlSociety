package in.pearlsociety.storage;

import in.pearlsociety.auth.AuthException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class FileSnifferAndStorageTest {

    @Test
    void detectProofMimeType_magicBytes_identifiesPngJpegWebpPdf() {
        assertEquals("image/png", FileSniffer.detectProofMimeType(new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00}));
        assertEquals("image/jpeg", FileSniffer.detectProofMimeType(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0}));
        assertEquals("image/webp", FileSniffer.detectProofMimeType("RIFF1234WEBP".getBytes(StandardCharsets.US_ASCII)));
        assertEquals("application/pdf", FileSniffer.detectProofMimeType("%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    void detectProofMimeType_spoofedTextOrBinary_throws415() {
        AuthException ex = assertThrows(AuthException.class,
                () -> FileSniffer.detectProofMimeType("<html>not an image</html>".getBytes(StandardCharsets.UTF_8)));
        assertEquals(HttpStatus.UNSUPPORTED_MEDIA_TYPE, ex.status());
        assertEquals("INVALID_MIME_TYPE", ex.code());
    }

    @Test
    void detectProofMimeType_oversized_throws413() {
        byte[] oversized = new byte[FileSniffer.MAX_PROOF_BYTES + 1];
        oversized[0] = (byte) 0x89;
        oversized[1] = 0x50;
        AuthException ex = assertThrows(AuthException.class, () -> FileSniffer.detectProofMimeType(oversized));
        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, ex.status());
    }

    @Test
    void localProofStorage_pathTraversal_rejected(@TempDir Path tempDir) {
        LocalProofStorage storage = new LocalProofStorage(tempDir.toString());
        assertThrows(AuthException.class, () -> storage.store("../escape.png", new byte[]{1, 2, 3}, "image/png"));
        assertThrows(AuthException.class, () -> storage.load("/etc/passwd"));
    }

    @Test
    void localProofStorage_storeLoadDelete_succeeds(@TempDir Path tempDir) {
        LocalProofStorage storage = new LocalProofStorage(tempDir.toString());
        byte[] data = "hello".getBytes(StandardCharsets.UTF_8);
        storage.store("proofs/1/2/test.png", data, "image/png");
        assertArrayEquals(data, storage.load("proofs/1/2/test.png"));
        storage.deleteQuietly("proofs/1/2/test.png");
        assertThrows(AuthException.class, () -> storage.load("proofs/1/2/test.png"));
    }
}
