import java.util.Objects;

public class Tag {
    private final String name;
    private final String description;

    public Tag(String name) {
        this(name, "");
    }

    public Tag(String name, String description) {
        this.name = Objects.requireNonNull(name, "name");
        this.description = description == null ? "" : description;
    }

    public String getName() { return name; }
    public String getDescription() { return description; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Tag)) return false;
        Tag tag = (Tag) o;
        return name.equalsIgnoreCase(tag.name);
    }

    @Override
    public int hashCode() {
        return name.toLowerCase().hashCode();
    }
}
