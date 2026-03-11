/**
 * Composite Pattern — Leaf node.
 * Stores string-based content in memory.
 */
class File extends FileSystemNode {

    private String content;

    File(String name) {
        super(name);
        this.content = "";
    }

    @Override
    boolean isDirectory() { return false; }

    @Override
    long getSize() { return content.length(); }

    void write(String text) {
        this.content = text;
        touch();
    }

    void append(String text) {
        this.content = content.isEmpty() ? text : content + "\n" + text;
        touch();
    }

    String read() { return content; }
}
