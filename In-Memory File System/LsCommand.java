import java.util.*;

class LsCommand implements Command {

    @Override
    public String execute(String[] args, FileSystem fs) {
        boolean detailed = false;
        List<String> paths = new ArrayList<>();
        for (String arg : args) {
            if (arg.equals("-l")) detailed = true;
            else paths.add(arg);
        }
        if (paths.isEmpty()) paths.add(".");

        LsFormatter formatter = detailed ? new DetailedLsFormatter() : new SimpleLsFormatter();
        StringBuilder result = new StringBuilder();

        for (String path : paths) {
            FileSystemNode node = fs.resolve(path);
            if (node == null) {
                result.append("ls: cannot access '").append(path)
                      .append("': No such file or directory\n");
            } else if (node.isDirectory()) {
                if (paths.size() > 1) result.append(path).append(":\n");
                String listing = formatter.format(((Directory) node).listChildren());
                if (!listing.isEmpty()) result.append(listing).append("\n");
            } else {
                result.append(formatter.format(List.of(node))).append("\n");
            }
        }
        return result.toString().stripTrailing();
    }
}
