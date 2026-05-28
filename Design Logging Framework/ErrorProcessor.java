public class ErrorProcessor extends LogProcessor {
    public ErrorProcessor(Appender appender) {
        super(LogLevel.ERROR, appender);
    }
}
