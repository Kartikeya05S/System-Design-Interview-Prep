class CatCommand implements Command {

    @Override
    public String execute(String[] args, FileSystem fs) {
        if (args.length == 0) return "cat: missing file operand";
        StringBuilder output = new StringBuilder();
        for (String path : args) {
            FileSystemNode node = fs.resolve(path);
            if (node == null) {
                output.append("cat: ").append(path).append(": No such file or directory\n");
            } else if (node.isDirectory()) {
                output.append("cat: ").append(path).append(": Is a directory\n");
            } else {
                output.append(((File) node).read()).append("\n");
            }
        }
        return output.toString().stripTrailing();
    }
}
