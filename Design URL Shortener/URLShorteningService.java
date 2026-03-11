/**
 * Main service for URL shortening operations
 * Handles all business logic for shortening, redirecting, and managing URLs
 */
public class URLShorteningService {
    private URLStorage storage;
    private String baseURL;  // Base URL for shortened links (e.g., "https://short.url/")

    public URLShorteningService(String baseURL) {
        this.storage = new URLStorage();
        this.baseURL = baseURL;
    }

    /**
     * Shorten a URL with optional custom alias and expiration
     */
    public ShortenURLResponse shortenURL(ShortenURLRequest request)
            throws URLAlreadyShortened, AliasAlreadyTakenException {

        String originalURL = request.getOriginalURL();
        String customAlias = request.getCustomAlias();
        Long expirationTimeInMinutes = request.getExpirationTimeInMinutes();

        // Validate the original URL
        if (!URLValidator.isValidURL(originalURL)) {
            ShortenURLResponse response = new ShortenURLResponse();
            response.setSuccess(false);
            response.setMessage("Invalid URL format");
            return response;
        }

        // Normalize the URL
        originalURL = URLValidator.normalizeURL(originalURL);

        // Check if URL is already shortened
        if (URLValidator.isAlreadyShortened(originalURL)) {
            throw new URLAlreadyShortened("URL appears to be already shortened");
        }

        String shortCode;
        String effectiveAlias = customAlias;

        // Handle custom alias
        if (customAlias != null && !customAlias.isEmpty()) {
            // Validate alias format
            if (!ShortCodeGenerator.isValidAlias(customAlias)) {
                ShortenURLResponse response = new ShortenURLResponse();
                response.setSuccess(false);
                response.setMessage("Invalid alias format. Use alphanumeric and hyphens only (max 20 chars)");
                return response;
            }

            // Check if alias is already taken
            if (storage.aliasExists(customAlias)) {
                throw new AliasAlreadyTakenException("Alias '" + customAlias + "' is already taken");
            }

            shortCode = customAlias;
        } else {
            // Generate a unique short code
            shortCode = generateUniqueShortCode();
        }

        // Create ShortenedURL object
        ShortenedURL shortenedURL = new ShortenedURL(shortCode, originalURL);

        // Set custom alias if provided
        if (customAlias != null && !customAlias.isEmpty()) {
            shortenedURL.setCustomAlias(customAlias);
        }

        // Set expiration time if provided
        if (expirationTimeInMinutes != null && expirationTimeInMinutes > 0) {
            long expirationTime = System.currentTimeMillis() + (expirationTimeInMinutes * 60 * 1000);
            shortenedURL.setExpirationTime(expirationTime);
        }

        // Store the shortened URL
        storage.store(shortenedURL);

        // Build response
        ShortenURLResponse response = new ShortenURLResponse();
        response.setSuccess(true);
        response.setShortCode(shortCode);
        response.setShortURL(baseURL + shortCode);
        response.setOriginalURL(originalURL);
        response.setCustomAlias(customAlias);
        response.setCreatedAt(shortenedURL.getCreatedAt());
        response.setExpirationTime(shortenedURL.getExpirationTime());
        response.setMessage("URL shortened successfully");

        return response;
    }

    /**
     * Redirect to original URL using short code
     */
    public RedirectResponse redirect(String shortCode) throws URLNotFoundException {
        ShortenedURL shortenedURL = storage.getByShortCode(shortCode);

        if (shortenedURL == null) {
            throw new URLNotFoundException("Short URL not found: " + shortCode);
        }

        // Check if URL is accessible
        if (!shortenedURL.isAccessible()) {
            if (shortenedURL.hasExpired()) {
                throw new URLNotFoundException("URL has expired: " + shortCode);
            }
            throw new URLNotFoundException("URL is no longer active: " + shortCode);
        }

        // Increment visit count
        shortenedURL.incrementVisitCount();

        // Build response
        RedirectResponse response = new RedirectResponse();
        response.setFound(true);
        response.setOriginalURL(shortenedURL.getOriginalURL());
        response.setVisitCount(shortenedURL.getVisitCount());
        response.setMessage("Redirecting to original URL");

        return response;
    }

    /**
     * Redirect using custom alias
     */
    public RedirectResponse redirectByAlias(String alias) throws URLNotFoundException {
        ShortenedURL shortenedURL = storage.getByAlias(alias);

        if (shortenedURL == null) {
            throw new URLNotFoundException("Alias not found: " + alias);
        }

        // Check if URL is accessible
        if (!shortenedURL.isAccessible()) {
            if (shortenedURL.hasExpired()) {
                throw new URLNotFoundException("URL has expired: " + alias);
            }
            throw new URLNotFoundException("URL is no longer active: " + alias);
        }

        // Increment visit count
        shortenedURL.incrementVisitCount();

        // Build response
        RedirectResponse response = new RedirectResponse();
        response.setFound(true);
        response.setOriginalURL(shortenedURL.getOriginalURL());
        response.setVisitCount(shortenedURL.getVisitCount());
        response.setMessage("Redirecting to original URL");

        return response;
    }

    /**
     * Get statistics for a shortened URL
     */
    public ShortenedURL getURLStats(String shortCode) throws URLNotFoundException {
        ShortenedURL shortenedURL = storage.getByShortCode(shortCode);

        if (shortenedURL == null) {
            throw new URLNotFoundException("Short URL not found: " + shortCode);
        }

        return shortenedURL;
    }

    /**
     * Deactivate a shortened URL
     */
    public boolean deactivateURL(String shortCode) throws URLNotFoundException {
        ShortenedURL shortenedURL = storage.getByShortCode(shortCode);

        if (shortenedURL == null) {
            throw new URLNotFoundException("Short URL not found: " + shortCode);
        }

        shortenedURL.setActive(false);
        return true;
    }

    /**
     * Delete a shortened URL
     */
    public boolean deleteURL(String shortCode) throws URLNotFoundException {
        ShortenedURL shortenedURL = storage.getByShortCode(shortCode);

        if (shortenedURL == null) {
            throw new URLNotFoundException("Short URL not found: " + shortCode);
        }

        storage.remove(shortCode);
        return true;
    }

    /**
     * Generate a unique short code that doesn't already exist
     */
    private synchronized String generateUniqueShortCode() {
        String shortCode;
        do {
            shortCode = ShortCodeGenerator.generateShortCode();
        } while (storage.shortCodeExists(shortCode));

        return shortCode;
    }

    /**
     * Cleanup expired URLs (can be called periodically)
     */
    public int cleanupExpiredURLs() {
        int removedCount = 0;
        for (ShortenedURL url : storage.getAllURLs()) {
            if (url.hasExpired()) {
                storage.remove(url.getShortCode());
                removedCount++;
            }
        }
        return removedCount;
    }

    /**
     * Get total number of shortened URLs
     */
    public int getTotalShortenedURLCount() {
        return storage.getTotalCount();
    }
}
