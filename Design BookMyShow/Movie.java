import java.time.Duration;
import java.util.UUID;

class Movie {
    private final String movieId;
    private final String title;
    private final String language;
    private final String genre;
    private final Duration duration;

    public Movie(String title, String language, String genre, Duration duration) {
        this.movieId = UUID.randomUUID().toString();
        this.title = title;
        this.language = language;
        this.genre = genre;
        this.duration = duration;
    }

    public String getMovieId() { return movieId; }
    public String getTitle() { return title; }
    public String getLanguage() { return language; }
    public String getGenre() { return genre; }
    public Duration getDuration() { return duration; }
}
