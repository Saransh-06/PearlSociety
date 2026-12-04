package in.pearlsociety.storage;

import in.pearlsociety.auth.AuthException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.net.URI;

/**
 * Private Cloudflare R2 storage adapter using the S3-compatible API.
 * Objects remain private; authenticated clients download through the backend.
 */
@Component
@ConditionalOnProperty(name = "pearl.storage.provider", havingValue = "r2")
public class R2ProofStorage implements ProofStorage {

    private static final Logger log = LoggerFactory.getLogger(R2ProofStorage.class);

    private final S3Client s3Client;
    private final String bucket;

    @Autowired
    public R2ProofStorage(
            @Value("${pearl.storage.r2.endpoint:}") String endpoint,
            @Value("${pearl.storage.r2.account-id:}") String accountId,
            @Value("${pearl.storage.r2.bucket:}") String bucket,
            @Value("${pearl.storage.r2.access-key-id:}") String accessKeyId,
            @Value("${pearl.storage.r2.secret-access-key:}") String secretAccessKey,
            @Value("${pearl.storage.r2.region:auto}") String region) {
        this(buildS3Client(endpoint, accountId, accessKeyId, secretAccessKey, region), bucket);
    }

    R2ProofStorage(S3Client s3Client, String bucket) {
        if (s3Client == null) {
            throw new IllegalStateException("R2 S3Client must not be null");
        }
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalStateException("R2_BUCKET must be configured when pearl.storage.provider=r2");
        }
        this.s3Client = s3Client;
        this.bucket = bucket.trim();
    }

    static String resolveEndpoint(String endpoint, String accountId) {
        if (endpoint != null && !endpoint.isBlank()) {
            return endpoint.trim();
        }
        if (accountId != null && !accountId.isBlank()) {
            return "https://" + accountId.trim() + ".r2.cloudflarestorage.com";
        }
        throw new IllegalStateException("R2_ENDPOINT or R2_ACCOUNT_ID must be configured when pearl.storage.provider=r2");
    }

    private static S3Client buildS3Client(
            String endpoint,
            String accountId,
            String accessKeyId,
            String secretAccessKey,
            String region) {
        if (accessKeyId == null || accessKeyId.isBlank() || secretAccessKey == null || secretAccessKey.isBlank()) {
            throw new IllegalStateException("R2_ACCESS_KEY_ID and R2_SECRET_ACCESS_KEY must be configured when pearl.storage.provider=r2");
        }
        String resolvedEndpoint = resolveEndpoint(endpoint, accountId);
        String effectiveRegion = (region == null || region.isBlank()) ? "auto" : region.trim();
        return S3Client.builder()
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .endpointOverride(URI.create(resolvedEndpoint))
                .region(Region.of(effectiveRegion))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(accessKeyId.trim(), secretAccessKey.trim())))
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(true)
                        .build())
                .build();
    }

    @Override
    public void store(String objectKey, byte[] content, String contentType) {
        validateObjectKey(objectKey);
        try {
            PutObjectRequest request = PutObjectRequest.builder()
                    .bucket(bucket)
                    .key(objectKey)
                    .contentType(contentType)
                    .build();
            s3Client.putObject(request, RequestBody.fromBytes(content));
        } catch (S3Exception e) {
            log.error("R2 upload failed key={} statusCode={} errorCode={}",
                    objectKey, e.statusCode(), e.awsErrorDetails() != null ? e.awsErrorDetails().errorCode() : "unknown");
            throw new AuthException(HttpStatus.INTERNAL_SERVER_ERROR, "STORAGE_ERROR", "Failed to store file in private storage");
        } catch (SdkException e) {
            log.error("R2 upload failed key={} errorType={}", objectKey, e.getClass().getSimpleName());
            throw new AuthException(HttpStatus.INTERNAL_SERVER_ERROR, "STORAGE_ERROR", "Failed to store file in private storage");
        }
    }

    @Override
    public byte[] load(String objectKey) {
        validateObjectKey(objectKey);
        try {
            GetObjectRequest request = GetObjectRequest.builder()
                    .bucket(bucket)
                    .key(objectKey)
                    .build();
            ResponseBytes<GetObjectResponse> response = s3Client.getObjectAsBytes(request);
            return response.asByteArray();
        } catch (NoSuchKeyException e) {
            throw new AuthException(HttpStatus.NOT_FOUND, "PROOF_NOT_FOUND", "Stored file not found");
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                throw new AuthException(HttpStatus.NOT_FOUND, "PROOF_NOT_FOUND", "Stored file not found");
            }
            log.error("R2 download failed key={} statusCode={} errorCode={}",
                    objectKey, e.statusCode(), e.awsErrorDetails() != null ? e.awsErrorDetails().errorCode() : "unknown");
            throw new AuthException(HttpStatus.INTERNAL_SERVER_ERROR, "STORAGE_ERROR", "Failed to read file from private storage");
        } catch (SdkException e) {
            log.error("R2 download failed key={} errorType={}", objectKey, e.getClass().getSimpleName());
            throw new AuthException(HttpStatus.INTERNAL_SERVER_ERROR, "STORAGE_ERROR", "Failed to read file from private storage");
        }
    }

    @Override
    public void deleteQuietly(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) return;
        try {
            validateObjectKey(objectKey);
            DeleteObjectRequest request = DeleteObjectRequest.builder()
                    .bucket(bucket)
                    .key(objectKey)
                    .build();
            s3Client.deleteObject(request);
        } catch (Exception e) {
            log.warn("R2 cleanup delete failed key={} errorType={}", objectKey, e.getClass().getSimpleName());
        }
    }

    private static void validateObjectKey(String objectKey) {
        if (objectKey == null || objectKey.isBlank() || objectKey.startsWith("/") || objectKey.contains("..")) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_STORAGE_KEY", "Invalid storage key");
        }
    }
}
