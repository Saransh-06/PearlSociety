package in.pearlsociety.storage;

import in.pearlsociety.auth.AuthException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Local filesystem storage adapter for development only.
 * Cloud deployments must use {@link GcsProofStorage} (pearl.storage.provider=gcs).
 */
@Component
@ConditionalOnProperty(name = "pearl.storage.provider", havingValue = "local", matchIfMissing = true)
public class LocalProofStorage implements ProofStorage {

    private final Path rootDir;

    public LocalProofStorage(@Value("${pearl.storage.local-root:${java.io.tmpdir}/pearl-society-proofs}") String rootPath) {
        this.rootDir = Path.of(rootPath).toAbsolutePath().normalize();
    }

    @Override
    public void store(String objectKey, byte[] content, String contentType) {
        Path target = resolveSafe(objectKey);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, content);
        } catch (IOException e) {
            throw new AuthException(HttpStatus.INTERNAL_SERVER_ERROR, "STORAGE_ERROR", "Failed to store file locally");
        }
    }

    @Override
    public byte[] load(String objectKey) {
        Path target = resolveSafe(objectKey);
        if (!Files.exists(target)) {
            throw new AuthException(HttpStatus.NOT_FOUND, "PROOF_NOT_FOUND", "Stored file not found");
        }
        try {
            return Files.readAllBytes(target);
        } catch (IOException e) {
            throw new AuthException(HttpStatus.INTERNAL_SERVER_ERROR, "STORAGE_ERROR", "Failed to read stored file");
        }
    }

    @Override
    public void deleteQuietly(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) return;
        try {
            Files.deleteIfExists(resolveSafe(objectKey));
        } catch (Exception ignored) {
        }
    }

    private Path resolveSafe(String objectKey) {
        if (objectKey == null || objectKey.isBlank() || objectKey.startsWith("/")) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_STORAGE_KEY", "Invalid storage key");
        }
        Path resolved = rootDir.resolve(objectKey).normalize();
        if (!resolved.startsWith(rootDir)) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_STORAGE_KEY", "Invalid storage key");
        }
        return resolved;
    }
}
