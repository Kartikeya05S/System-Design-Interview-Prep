/**
 * Represents a shortened URL entry with metadata
 */
public class ShortenedURL {
    private String shortCode;           // Unique identifier for the short URL
    private String originalURL;          // The long URL
    private String customAlias;          // Optional custom alias
    private long createdAt;              // Timestamp of creation
    private Long expirationTime;         // Optional expiration timestamp (null if no expiration)
    private long visitCount;             // Number of times this URL has been accessed
    private boolean isActive;            // Whether this short URL is active

    public ShortenedURL(String shortCode, String originalURL) {
        this.shortCode = shortCode;
        this.originalURL = originalURL;
        this.createdAt = System.currentTimeMillis();
        this.visitCount = 0;
        this.isActive = true;
        this.expirationTime = null;
        this.customAlias = null;
    }

    // Getters and setters
    public String getShortCode() {
        return shortCode;
    }

    public void setShortCode(String shortCode) {
        this.shortCode = shortCode;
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

    public Long getExpirationTime() {
        return expirationTime;
    }

    public void setExpirationTime(Long expirationTime) {
        this.expirationTime = expirationTime;
    }

    public long getVisitCount() {
        return visitCount;
    }

    public void incrementVisitCount() {
        this.visitCount++;
    }

    public boolean isActive() {
        return isActive;
    }

    public void setActive(boolean active) {
        isActive = active;
    }

    /**
     * Check if this URL has expired
     */
    public boolean hasExpired() {
        if (expirationTime == null) {
            return false; // No expiration set
        }
        return System.currentTimeMillis() > expirationTime;
    }

    /**
     * Check if this URL is accessible (active and not expired)
     */
    public boolean isAccessible() {
        return isActive && !hasExpired();
    }
}
