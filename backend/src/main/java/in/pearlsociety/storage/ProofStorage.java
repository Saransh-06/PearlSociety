package in.pearlsociety.storage;

public interface ProofStorage {
    void store(String objectKey, byte[] content, String contentType);

    byte[] load(String objectKey);

    void deleteQuietly(String objectKey);
}
