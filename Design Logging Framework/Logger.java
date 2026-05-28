/**
 * Facade over the chain. Callers use logger.info("..."), logger.error("...")
 * and never touch the processors. A minimum level filters out anything below
 * the configured threshold before it even enters the chain.
 */
public class Logger {
    private final LogProcessor chain;
    private final LogLevel minLevel;

    public Logger(LogProcessor chain, LogLevel minLevel) {
        this.chain = chain;
        this.minLevel = minLevel;
    }

    public void debug(String message) {
        log(LogLevel.DEBUG, message);
    }

    public void info(String message) {
        log(LogLevel.INFO, message);
    }

    public void warn(String message) {
        log(LogLevel.WARNING, message);
    }

    public void error(String message) {
        log(LogLevel.ERROR, message);
    }

    private void log(LogLevel level, String message) {
        if (level.getSeverity() < minLevel.getSeverity()) {
            return; // below threshold — skip
        }
        chain.log(level, message);
    }
}
