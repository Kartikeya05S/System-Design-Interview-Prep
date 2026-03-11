import java.time.format.DateTimeFormatter;
import java.util.*;

/** Strategy: detailed listing matching ls -l format. */
class DetailedLsFormatter implements LsFormatter {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("MMM dd HH:mm");

    @Override
    public String format(List<FileSystemNode> nodes) {
        StringBuilder sb = new StringBuilder();
        nodes.stream()
                .sorted(Comparator.comparing(FileSystemNode::getName))
                .forEach(n -> {
                    String type = n.isDirectory() ? "d" : "-";
                    String name = n.isDirectory() ? n.getName() + "/" : n.getName();
                    sb.append(String.format("%srwxr-xr-x  %8d  %s  %s%n",
                            type, n.getSize(), n.getModifiedAt().format(FMT), name));
                });
        return sb.toString().stripTrailing();
    }
}
