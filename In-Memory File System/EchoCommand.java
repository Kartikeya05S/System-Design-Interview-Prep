class EchoCommand implements Command {

    @Override
    public String execute(String[] args, FileSystem fs) {
        // Scan for redirection operators >> then >
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals(">>") && i + 1 < args.length) {
                return redirect(joinArgs(args, 0, i), args[i + 1], fs, true);
            }
            if (args[i].equals(">") && i + 1 < args.length) {
                return redirect(joinArgs(args, 0, i), args[i + 1], fs, false);
            }
        }
        return String.join(" ", args);
    }

    private String redirect(String text, String path, FileSystem fs, boolean append) {
        FileSystemNode node = fs.resolve(path);
        if (node == null) {
            Object[] result = fs.resolveParent(path);
            if (result == null) return "echo: " + path + ": No such file or directory";
            Directory parent = (Directory) result[0];
            String name = (String) result[1];
            File f = new File(name);
            parent.add(f);
            node = f;
        }
        if (node.isDirectory()) return "echo: " + path + ": Is a directory";
        File file = (File) node;
        if (append) file.append(text);
        else        file.write(text);
        return "";
    }

    private String joinArgs(String[] args, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to; i++) {
            if (i > from) sb.append(" ");
            sb.append(args[i]);
        }
        return sb.toString();
    }
}
