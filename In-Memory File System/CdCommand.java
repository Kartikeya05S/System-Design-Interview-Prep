class CdCommand implements Command {

    @Override
    public String execute(String[] args, FileSystem fs) {
        String path = (args.length > 0) ? args[0] : "/";
        return fs.changeDirectory(path);
    }
}
