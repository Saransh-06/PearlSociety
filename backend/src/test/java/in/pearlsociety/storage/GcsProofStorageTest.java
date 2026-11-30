package in.pearlsociety.storage;

import com.google.cloud.storage.Blob;
import com.google.cloud.storage.BlobId;
import com.google.cloud.storage.BlobInfo;
import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageException;
import in.pearlsociety.auth.AuthException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class GcsProofStorageTest {

    @Test
    void constructor_blankBucket_failsFast() {
        Storage storage = mock(Storage.class);
        assertThrows(IllegalStateException.class, () -> new GcsProofStorage(storage, "  "));
    }

    @Test
    void storeAndLoad_validObject_succeeds() {
        Storage storage = mock(Storage.class);
        Blob blob = mock(Blob.class);
        when(blob.exists()).thenReturn(true);
        when(blob.getContent()).thenReturn(new byte[]{1, 2, 3});
        when(storage.get(BlobId.of("pearl-private", "proofs/1/2/abc.png"))).thenReturn(blob);

        GcsProofStorage gcs = new GcsProofStorage(storage, "pearl-private");
        gcs.store("proofs/1/2/abc.png", new byte[]{1, 2, 3}, "image/png");
        byte[] loaded = gcs.load("proofs/1/2/abc.png");

        assertArrayEquals(new byte[]{1, 2, 3}, loaded);
        verify(storage).create(any(BlobInfo.class), eq(new byte[]{1, 2, 3}));
    }

    @Test
    void store_gcsFailure_throwsStorageErrorWithoutLeakingBucket() {
        Storage storage = mock(Storage.class);
        when(storage.create(any(BlobInfo.class), any(byte[].class)))
                .thenThrow(new StorageException(503, "GCS unavailable"));

        GcsProofStorage gcs = new GcsProofStorage(storage, "pearl-private");
        AuthException ex = assertThrows(AuthException.class,
                () -> gcs.store("proofs/1/2/abc.png", new byte[]{1}, "image/png"));
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, ex.status());
        assertEquals("STORAGE_ERROR", ex.code());
        assertFalse(ex.getMessage().contains("pearl-private"));
    }

    @Test
    void load_missingObjectOrTraversalKey_throwsExpectedErrors() {
        Storage storage = mock(Storage.class);
        when(storage.get(BlobId.of("pearl-private", "proofs/1/2/missing.png"))).thenReturn(null);

        GcsProofStorage gcs = new GcsProofStorage(storage, "pearl-private");

        AuthException notFound = assertThrows(AuthException.class,
                () -> gcs.load("proofs/1/2/missing.png"));
        assertEquals(HttpStatus.NOT_FOUND, notFound.status());
        assertEquals("PROOF_NOT_FOUND", notFound.code());

        AuthException badKey = assertThrows(AuthException.class,
                () -> gcs.load("../etc/passwd"));
        assertEquals(HttpStatus.BAD_REQUEST, badKey.status());
        assertEquals("INVALID_STORAGE_KEY", badKey.code());
    }

    @Test
    void deleteQuietly_swallowsStorageExceptions() {
        Storage storage = mock(Storage.class);
        when(storage.delete(any(BlobId.class))).thenThrow(new StorageException(500, "Transient"));

        GcsProofStorage gcs = new GcsProofStorage(storage, "pearl-private");
        assertDoesNotThrow(() -> gcs.deleteQuietly("proofs/1/2/abc.png"));
    }
}
