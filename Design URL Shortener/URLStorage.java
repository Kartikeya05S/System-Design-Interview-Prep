/**
 * Data access layer for managing storage and retrieval of shortened URLs
 * Can be extended to support database, cache, or file-based storage
 */

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class URLStorage {
    // Map: shortCode -> ShortenedURL
    private Map<String, ShortenedURL> shortCodeMap;

    // Map: originalURL -> List of ShortenedURL (for tracking all short URLs of a long URL)
    private Map<String, List<ShortenedURL>> originalURLMap;

    // Map: customAlias -> ShortenedURL (for quick lookup of custom aliases)
    private Map<String, ShortenedURL> aliasMap;

    public URLStorage() {
        this.shortCodeMap = new ConcurrentHashMap<>();
        this.originalURLMap = new ConcurrentHashMap<>();
        this.aliasMap = new ConcurrentHashMap<>();
    }

    /**
     * Store a shortened URL
     */
    public void store(ShortenedURL shortenedURL) {
        shortCodeMap.put(shortenedURL.getShortCode(), shortenedURL);

        String originalURL = shortenedURL.getOriginalURL();
        originalURLMap.computeIfAbsent(originalURL, k -> new ArrayList<>()).add(shortenedURL);

        if (shortenedURL.getCustomAlias() != null) {
            aliasMap.put(shortenedURL.getCustomAlias(), shortenedURL);
        }
    }

    /**
     * Retrieve a shortened URL by short code
     */
    public ShortenedURL getByShortCode(String shortCode) {
        return shortCodeMap.get(shortCode);
    }

    /**
     * Retrieve a shortened URL by custom alias
     */
    public ShortenedURL getByAlias(String alias) {
        return aliasMap.get(alias);
    }

    /**
     * Check if a custom alias already exists
     */
    public boolean aliasExists(String alias) {
        return aliasMap.containsKey(alias);
    }

    /**
     * Check if a short code already exists
     */
    public boolean shortCodeExists(String shortCode) {
        return shortCodeMap.containsKey(shortCode);
    }

    /**
     * Get all short URLs for a given original URL
     */
    public List<ShortenedURL> getByOriginalURL(String originalURL) {
        return originalURLMap.getOrDefault(originalURL, new ArrayList<>());
    }

    /**
     * Remove a shortened URL (for expiration cleanup)
     */
    public void remove(String shortCode) {
        ShortenedURL removed = shortCodeMap.remove(shortCode);
        if (removed != null) {
            String originalURL = removed.getOriginalURL();
            List<ShortenedURL> list = originalURLMap.get(originalURL);
            if (list != null) {
                list.remove(removed);
            }

            if (removed.getCustomAlias() != null) {
                aliasMap.remove(removed.getCustomAlias());
            }
        }
    }

    /**
     * Get total number of shortened URLs
     */
    public int getTotalCount() {
        return shortCodeMap.size();
    }

    /**
     * Get all shortened URLs (for monitoring/cleanup)
     */
    public Collection<ShortenedURL> getAllURLs() {
        return shortCodeMap.values();
    }
}
