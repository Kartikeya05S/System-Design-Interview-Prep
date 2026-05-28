import java.util.ArrayList;
import java.util.List;

/**
 * Writes to a "file". To keep the demo free of disk artifacts this buffers lines
 * in memory; a real implementation would append to a FileWriter here instead.
 */
public class FileAppender implements Appender {
    private final String fileName;
    private final List<String> lines = new ArrayList<>();

    public FileAppender(String fileName) {
        this.fileName = fileName;
    }

    @Override
    public void append(LogLevel level, String message) {
        lines.add("[" + level + "] " + message);
    }

    /** Show what was written — stands in for reading the file back. */
    public void dump() {
        System.out.println("===== contents of " + fileName + " =====");
        for (String line : lines) {
            System.out.println(line);
        }
        System.out.println("==============================");
    }
}
