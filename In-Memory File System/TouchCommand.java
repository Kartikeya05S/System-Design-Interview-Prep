class TouchCommand implements Command {

    @Override
    public String execute(String[] args, FileSystem fs) {
        if (args.length == 0) return "touch: missing file operand";
        StringBuilder errors = new StringBuilder();
        for (String path : args) {
            ParentRef result = fs.resolveParent(path);
            if (result == null) {
                errors.append("touch: cannot touch '").append(path)
                      .append("': No such file or directory\n");
                continue;
            }
            Directory parent = result.directory;
            String name = result.name;
            FileSystemNode existing = parent.get(name);
            if (existing != null) {
                existing.touch();     // update mtime like real touch
            } else {
                parent.add(new File(name));
            }
        }
        return errors.toString().stripTrailing();
    }
}
