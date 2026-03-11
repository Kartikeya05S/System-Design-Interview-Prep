import java.time.LocalDateTime;

/**
 * Composite Pattern — abstract component.
 * Represents either a File (leaf) or Directory (composite).
 */
abstract class FileSystemNode {

    protected String name;
    protected Directory parent;
    protected LocalDateTime createdAt;
    protected LocalDateTime modifiedAt;

    FileSystemNode(String name) {
        this.name = name;
        this.createdAt = LocalDateTime.now();
        this.modifiedAt = LocalDateTime.now();
    }

    String getName() { return name; }

    Directory getParent() { return parent; }

    void setParent(Directory parent) { this.parent = parent; }

    LocalDateTime getModifiedAt() { return modifiedAt; }

    /** Update modification timestamp (used by touch command). */
    void touch() { this.modifiedAt = LocalDateTime.now(); }

    abstract boolean isDirectory();

    abstract long getSize();
}
