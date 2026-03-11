/** A document that can be indexed and searched. */
class Document {

    private final String id;
    private final String title;
    private final String content;

    Document(String id, String title, String content) {
        this.id = id;
        this.title = title;
        this.content = content;
    }

    String getId() { return id; }
    String getTitle() { return title; }
    String getContent() { return content; }

    @Override
    public String toString() {
        return "[" + id + "] " + title;
    }
}
