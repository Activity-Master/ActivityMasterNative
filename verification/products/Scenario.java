package verification;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;

public class Scenario {
    public static void main(String[] args) {
        System.setProperty("HTTP_PORT", "0");
        var request = LauncherDiscoveryRequestBuilder.request()
                .selectors(DiscoverySelectors.selectMethod(args[0])).build();
        var report = new SummaryGeneratingListener();
        LauncherFactory.create().execute(request, report);
        var result = report.getSummary();
        if (result.getTestsFoundCount() != 1 || result.getTestsSucceededCount() != 1 ||
                !result.getFailures().isEmpty() || result.getTestsSkippedCount() != 0) {
            result.getFailures().forEach(failure -> failure.getException().printStackTrace());
            System.exit(1);
        }
        System.out.println("Verified " + args[0]);
        System.exit(0);
    }
}
