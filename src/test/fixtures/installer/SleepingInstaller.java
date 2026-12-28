package fixtures;

/**
 * A sleeping fixture installer.
 */
public class SleepingInstaller {
    /**
     * Sleeps for a long time, used to test process timeouts.
     */
    public static void main(String[] arguments) throws Exception {
        Thread.sleep(1_000_000);
    }
}
