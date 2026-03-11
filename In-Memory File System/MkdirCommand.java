class MkdirCommand implements Command {

    @Override
    public String execute(String[] args, FileSystem fs) {
        if (args.length == 0) return "mkdir: missing operand";
        StringBuilder errors = new StringBuilder();
        for (String path : args) {
            Object[] result = fs.resolveParent(path);
            if (result == null) {
                errors.append("mkdir: cannot create directory '").append(path)
                      .append("': No such file or directory\n");
                continue;
            }
            Directory parent = (Directory) result[0];
            String name = (String) result[1];
            if (parent.contains(name)) {
                errors.append("mkdir: cannot create directory '").append(path)
                      .append("': File exists\n");
                continue;
            }
            parent.add(new Directory(name));
        }
        return errors.toString().stripTrailing();
    }
}
