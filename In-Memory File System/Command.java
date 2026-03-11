/**
 * Command Pattern — every shell command implements this interface.
 * New commands can be added and registered with Shell without modifying any existing class.
 */
interface Command {
    /**
     * @param args tokenised arguments (everything after the command name)
     * @param fs   the live file system state
     * @return output string to print, or empty string for silent success
     */
    String execute(String[] args, FileSystem fs);
}
