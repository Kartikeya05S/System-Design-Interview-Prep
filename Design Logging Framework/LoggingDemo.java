public class LoggingDemo {
    public static void main(String[] args) {
        Appender console = new ConsoleAppender();
        FileAppender errorFile = new FileAppender("errors.log");

        // Build the chain: DEBUG -> INFO -> WARNING -> ERROR.
        // Most levels go to the console; ERROR is routed to a file instead.
        LogProcessor chain = new DebugProcessor(console);
        chain.setNext(new InfoProcessor(console))
             .setNext(new WarningProcessor(console))
             .setNext(new ErrorProcessor(errorFile));

        // Threshold = INFO, so DEBUG lines are filtered out before the chain.
        Logger logger = new Logger(chain, LogLevel.INFO);

        System.out.println("--- logging at min level INFO ---");
        logger.debug("connecting to db");        // dropped (below threshold)
        logger.info("server started on port 8080");
        logger.warn("disk usage at 85%");
        logger.error("failed to write to cache"); // goes to the file, not console
        logger.info("request handled in 12ms");
        logger.error("null pointer in handler");  // goes to the file

        System.out.println("\n--- the ERROR appender's file ---");
        errorFile.dump();
    }
}
