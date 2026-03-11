/**
 * Response object returned after shortening a URL
 */
public class ShortenURLResponse {
    private String shortCode;
    private String shortURL;           // Full short URL (e.g., https://short.url/abc123)
    private String originalURL;
    private String customAlias;
    private long createdAt;
    private Long expirationTime;
    private boolean success;
    private String message;

    public ShortenURLResponse() {
        this.success = true;
    }

    // Getters and setters
    public String getShortCode() {
        return shortCode;
    }

    public void setShortCode(String shortCode) {
        this.shortCode = shortCode;
    }

    public String getShortURL() {
        return shortURL;
    }

    public void setShortURL(String shortURL) {
        this.shortURL = shortURL;
    }

    public String getOriginalURL() {
        return originalURL;
    }

    public void setOriginalURL(String originalURL) {
        this.originalURL = originalURL;
    }

    public String getCustomAlias() {
        return customAlias;
    }

    public void setCustomAlias(String customAlias) {
        this.customAlias = customAlias;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(long createdAt) {
        this.createdAt = createdAt;
    }

    public Long getExpirationTime() {
        return expirationTime;
    }

    public void setExpirationTime(Long expirationTime) {
        this.expirationTime = expirationTime;
    }

    public boolean isSuccess() {
        return success;
    }

    public void setSuccess(boolean success) {
        this.success = success;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    @Override
    public String toString() {
        return "ShortenURLResponse{" +
                "shortCode='" + shortCode + '\'' +
                ", shortURL='" + shortURL + '\'' +
                ", originalURL='" + originalURL + '\'' +
                ", customAlias='" + customAlias + '\'' +
                ", createdAt=" + createdAt +
                ", expirationTime=" + expirationTime +
                ", success=" + success +
                ", message='" + message + '\'' +
                '}';
    }
}
