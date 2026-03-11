import java.util.*;
import java.util.stream.Collectors;

/** Strategy: plain listing — directories get a trailing slash. */
class SimpleLsFormatter implements LsFormatter {

    @Override
    public String format(List<FileSystemNode> nodes) {
        return nodes.stream()
                .sorted(Comparator.comparing(FileSystemNode::getName))
                .map(n -> n.isDirectory() ? n.getName() + "/" : n.getName())
                .collect(Collectors.joining("  "));
    }
}
