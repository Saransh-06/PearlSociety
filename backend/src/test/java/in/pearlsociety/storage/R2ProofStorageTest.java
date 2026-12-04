package in.pearlsociety.storage;

import in.pearlsociety.auth.AuthException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class R2ProofStorageTest {

    @Mock
    private S3Client s3Client;

    @Test
    void storeUploadsPrivateObjectWithContentType() {
        when(s3Client.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder().build());

        R2ProofStorage storage = new R2ProofStorage(s3Client, "pearl-proofs");
        byte[] payload = "proof-bytes".getBytes(StandardCharsets.UTF_8);

        storage.store("soc-1/proofs/abc.png", payload, "image/png");

        ArgumentCaptor<PutObjectRequest> captor = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(s3Client).putObject(captor.capture(), any(RequestBody.class));
        assertEquals("pearl-proofs", captor.getValue().bucket());
        assertEquals("soc-1/proofs/abc.png", captor.getValue().key());
        assertEquals("image/png", captor.getValue().contentType());
    }

    @Test
    void loadReturnsBytesAndMapsMissingKeyTo404() {
        R2ProofStorage storage = new R2ProofStorage(s3Client, "pearl-proofs");
        byte[] expected = "statement-csv".getBytes(StandardCharsets.UTF_8);
        when(s3Client.getObjectAsBytes(any(GetObjectRequest.class)))
                .thenReturn(ResponseBytes.fromByteArray(GetObjectResponse.builder().build(), expected));

        byte[] actual = storage.load("soc-1/statements/jan.csv");
        assertArrayEquals(expected, actual);

        when(s3Client.getObjectAsBytes(any(GetObjectRequest.class)))
                .thenThrow(NoSuchKeyException.builder().message("missing").build());

        AuthException ex = assertThrows(AuthException.class, () -> storage.load("soc-1/statements/missing.csv"));
        assertEquals(404, ex.status().value());
        assertEquals("PROOF_NOT_FOUND", ex.code());
    }

    @Test
    void rejectsPathTraversalKeysAndMapsS3Errors() {
        R2ProofStorage storage = new R2ProofStorage(s3Client, "pearl-proofs");

        AuthException badKey = assertThrows(AuthException.class,
                () -> storage.store("../secret.png", new byte[]{1}, "image/png"));
        assertEquals(400, badKey.status().value());

        when(s3Client.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenThrow(S3Exception.builder().statusCode(500).message("R2 error").build());

        AuthException storageErr = assertThrows(AuthException.class,
                () -> storage.store("soc-1/proofs/abc.png", new byte[]{1}, "image/png"));
        assertEquals(500, storageErr.status().value());
        assertEquals("STORAGE_ERROR", storageErr.code());
    }

    @Test
    void deleteQuietlySwallowsErrorsAndResolvesEndpointFromAccountId() {
        R2ProofStorage storage = new R2ProofStorage(s3Client, "pearl-proofs");
        when(s3Client.deleteObject(any(DeleteObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(500).message("boom").build());

        assertDoesNotThrow(() -> storage.deleteQuietly("soc-1/proofs/abc.png"));
        assertEquals("https://acct123.r2.cloudflarestorage.com",
                R2ProofStorage.resolveEndpoint("", "acct123"));
    }
}
