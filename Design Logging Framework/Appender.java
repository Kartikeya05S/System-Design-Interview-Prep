/**
 * Strategy pattern: where a log line is written (console, file, network, ...).
 * Processors decide *whether* to log; appenders decide *where*. They vary
 * independently — that's the whole point of splitting them.
 */
public interface Appender {
    void append(LogLevel level, String message);
}
