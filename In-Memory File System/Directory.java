import java.util.*;

/**
 * Composite Pattern — Composite node.
 * Holds an ordered map of child FileSystemNodes.
 */
class Directory extends FileSystemNode {

    private final Map<String, FileSystemNode> children;

    Directory(String name) {
        super(name);
        this.children = new LinkedHashMap<>();
    }

    @Override
    boolean isDirectory() { return true; }

    @Override
    long getSize() {
        return children.values().stream().mapToLong(FileSystemNode::getSize).sum();
    }

    void add(FileSystemNode node) {
        children.put(node.getName(), node);
        node.setParent(this);
    }

    FileSystemNode get(String name) { return children.get(name); }

    boolean contains(String name) { return children.containsKey(name); }

    List<FileSystemNode> listChildren() { return new ArrayList<>(children.values()); }
}
