import java.util.List;

/**
 * Strategy Pattern — defines how ls output is formatted.
 * Swap implementations to change listing style without touching LsCommand.
 */
interface LsFormatter {
    String format(List<FileSystemNode> nodes);
}
