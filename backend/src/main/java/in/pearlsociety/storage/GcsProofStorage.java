package in.pearlsociety.storage;

import com.google.cloud.storage.Blob;
import com.google.cloud.storage.BlobId;
import com.google.cloud.storage.BlobInfo;
import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageException;
import com.google.cloud.storage.StorageOptions;
import in.pearlsociety.auth.AuthException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Private Google Cloud Storage adapter. Objects are never made public;
 * authenticated clients download through the backend proof endpoint.
 */
@Component
@ConditionalOnProperty(name = "pearl.storage.provider", havingValue = "gcs")
public class GcsProofStorage implements ProofStorage {

    private static final Logger log = LoggerFactory.getLogger(GcsProofStorage.class);

    private final Storage storage;
    private final String bucket;

    @Autowired
    public GcsProofStorage(@Value("${pearl.storage.bucket:}") String bucket) {
        this(StorageOptions.getDefaultInstance().getService(), bucket);
    }

    GcsProofStorage(Storage storage, String bucket) {
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalStateException("GCS_BUCKET must be configured when pearl.storage.provider=gcs");
        }
        this.storage = storage;
        this.bucket = bucket.trim();
    }

    @Override
    public void store(String objectKey, byte[] content, String contentType) {
        validateObjectKey(objectKey);
        try {
            BlobInfo blobInfo = BlobInfo.newBuilder(BlobId.of(bucket, objectKey))
                    .setContentType(contentType)
                    .build();
            storage.create(blobInfo, content);
        } catch (StorageException e) {
            log.error("GCS upload failed key={} code={} reason={}", objectKey, e.getCode(), e.getReason());
            throw new AuthException(HttpStatus.INTERNAL_SERVER_ERROR, "STORAGE_ERROR", "Failed to store file in private storage");
        }
    }

    @Override
    public byte[] load(String objectKey) {
        validateObjectKey(objectKey);
        try {
            Blob blob = storage.get(BlobId.of(bucket, objectKey));
            if (blob == null || !blob.exists()) {
                throw new AuthException(HttpStatus.NOT_FOUND, "PROOF_NOT_FOUND", "Stored file not found");
            }
            return blob.getContent();
        } catch (AuthException ae) {
            throw ae;
        } catch (StorageException e) {
            log.error("GCS download failed key={} code={} reason={}", objectKey, e.getCode(), e.getReason());
            throw new AuthException(HttpStatus.INTERNAL_SERVER_ERROR, "STORAGE_ERROR", "Failed to read file from private storage");
        }
    }

    @Override
    public void deleteQuietly(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) return;
        try {
            validateObjectKey(objectKey);
            storage.delete(BlobId.of(bucket, objectKey));
        } catch (Exception e) {
            log.warn("GCS cleanup delete failed key={} errorType={}", objectKey, e.getClass().getSimpleName());
        }
    }

    private static void validateObjectKey(String objectKey) {
        if (objectKey == null || objectKey.isBlank() || objectKey.startsWith("/") || objectKey.contains("..")) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_STORAGE_KEY", "Invalid storage key");
        }
    }
}
