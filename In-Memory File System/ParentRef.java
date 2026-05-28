/**
 * Where a new node should be created: the parent directory plus the leaf name.
 * A tiny typed holder so creation commands don't juggle an Object[] and casts.
 */
class ParentRef {
    final Directory directory;
    final String name;

    ParentRef(Directory directory, String name) {
        this.directory = directory;
        this.name = name;
    }
}
