/**
 * Request object for shortening a URL with optional parameters
 */
public class ShortenURLRequest {
    private String originalURL;
    private String customAlias;              // Optional
    private Long expirationTimeInMinutes;    // Optional, null means no expiration

    public ShortenURLRequest(String originalURL) {
        this.originalURL = originalURL;
        this.customAlias = null;
        this.expirationTimeInMinutes = null;
    }

    // Getters and setters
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

    public Long getExpirationTimeInMinutes() {
        return expirationTimeInMinutes;
    }

    public void setExpirationTimeInMinutes(Long expirationTimeInMinutes) {
        this.expirationTimeInMinutes = expirationTimeInMinutes;
    }

    @Override
    public String toString() {
        return "ShortenURLRequest{" +
                "originalURL='" + originalURL + '\'' +
                ", customAlias='" + customAlias + '\'' +
                ", expirationTimeInMinutes=" + expirationTimeInMinutes +
                '}';
    }
}
