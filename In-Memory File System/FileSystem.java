/**
 * Core engine: manages the node tree, current directory, and path resolution.
 * Supports both absolute paths (/home/alice) and relative paths (../docs, .).
 */
class FileSystem {

    private final Directory root;
    private Directory current;

    FileSystem() {
        this.root = new Directory("/");
        this.current = root;
    }

    Directory getRoot() { return root; }

    Directory getCurrent() { return current; }

    // ─── Path Utilities ───────────────────────────────────────────────────────

    String pwd() {
        return computeAbsPath(current);
    }

    private String computeAbsPath(FileSystemNode node) {
        if (node.getParent() == null) return "/";
        StringBuilder sb = new StringBuilder();
        FileSystemNode n = node;
        while (n.getParent() != null) {
            sb.insert(0, "/" + n.getName());
            n = n.getParent();
        }
        return sb.toString();
    }

    /**
     * Resolve an absolute or relative path to a node.
     * Returns null if any segment does not exist.
     */
    FileSystemNode resolve(String path) {
        if (path == null || path.isEmpty()) return current;
        FileSystemNode node = path.startsWith("/") ? root : current;
        for (String part : path.split("/")) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..")) {
                node = (node.getParent() != null) ? node.getParent() : node;
            } else if (node instanceof Directory) {
                FileSystemNode child = ((Directory) node).get(part);
                if (child == null) return null;
                node = child;
            } else {
                return null; // tried to descend into a file
            }
        }
        return node;
    }

    /**
     * Returns the parent directory and leaf name for creation operations,
     * or null if the parent path does not resolve to a directory.
     */
    ParentRef resolveParent(String path) {
        int lastSlash = path.lastIndexOf('/');
        String name, parentPath;
        if (lastSlash < 0) {
            name = path;
            parentPath = ".";
        } else if (lastSlash == 0) {
            name = path.substring(1);
            parentPath = "/";
        } else {
            name = path.substring(lastSlash + 1);
            parentPath = path.substring(0, lastSlash);
        }
        FileSystemNode parent = resolve(parentPath);
        if (parent == null || !parent.isDirectory()) return null;
        return new ParentRef((Directory) parent, name);
    }

    // ─── Mutation ─────────────────────────────────────────────────────────────

    /** Returns an error message on failure, empty string on success. */
    String changeDirectory(String path) {
        FileSystemNode node = resolve(path);
        if (node == null)          return "cd: " + path + ": No such file or directory";
        if (!node.isDirectory())   return "cd: " + path + ": Not a directory";
        current = (Directory) node;
        return "";
    }
}
