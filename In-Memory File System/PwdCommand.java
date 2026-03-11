class PwdCommand implements Command {

    @Override
    public String execute(String[] args, FileSystem fs) {
        return fs.pwd();
    }
}
