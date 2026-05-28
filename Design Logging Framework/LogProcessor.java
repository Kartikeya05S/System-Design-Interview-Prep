/**
 * Chain of Responsibility: each processor handles exactly one level and forwards
 * anything else down the chain. The caller doesn't know or care which link
 * handles the message — it just hands it to the head of the chain.
 *
 * Each processor carries its own Appender, so different levels can be routed to
 * different destinations (e.g. ERROR -> file, everything else -> console).
 */
public abstract class LogProcessor {
    private final LogLevel level;
    private final Appender appender;
    private LogProcessor next;

    protected LogProcessor(LogLevel level, Appender appender) {
        this.level = level;
        this.appender = appender;
    }

    public LogProcessor setNext(LogProcessor next) {
        this.next = next;
        return next; // return next so callers can chain .setNext(...).setNext(...)
    }

    public void log(LogLevel requested, String message) {
        if (requested == level) {
            appender.append(requested, message);
        } else if (next != null) {
            next.log(requested, message);
        }
        // If no link handles it, the message is silently dropped — fine here.
    }
}
