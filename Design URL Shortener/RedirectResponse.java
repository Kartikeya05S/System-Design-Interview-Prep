/**
 * Response object for redirect requests
 */
public class RedirectResponse {
    private String originalURL;
    private long visitCount;
    private boolean found;
    private String message;

    public RedirectResponse() {
        this.found = false;
    }

    // Getters and setters
    public String getOriginalURL() {
        return originalURL;
    }

    public void setOriginalURL(String originalURL) {
        this.originalURL = originalURL;
    }

    public long getVisitCount() {
        return visitCount;
    }

    public void setVisitCount(long visitCount) {
        this.visitCount = visitCount;
    }

    public boolean isFound() {
        return found;
    }

    public void setFound(boolean found) {
        this.found = found;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    @Override
    public String toString() {
        return "RedirectResponse{" +
                "originalURL='" + originalURL + '\'' +
                ", visitCount=" + visitCount +
                ", found=" + found +
                ", message='" + message + '\'' +
                '}';
    }
}
