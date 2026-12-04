package verification;

import com.guicedee.activitymaster.cerialmaster.CerialMasterService;
import com.guicedee.activitymaster.cerialmaster.client.ComPortConnection;
import com.guicedee.activitymaster.cerialmaster.client.Config;
import com.guicedee.activitymaster.cerialmaster.client.MessageSpec;
import com.guicedee.activitymaster.cerialmaster.client.TimedComPortSender;
import com.guicedee.cerial.enumerations.BaudRate;
import com.guicedee.cerial.enumerations.DataBits;
import com.guicedee.cerial.enumerations.FlowControl;
import com.guicedee.cerial.enumerations.Parity;
import com.guicedee.cerial.enumerations.StopBits;
import com.guicedee.client.IGuiceContext;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public class SerialExchange {
    public static void main(String[] args) throws Exception {
        String device = System.getenv("CERIAL_PORT_71_DEVICE");
        if (device == null || !device.startsWith("/dev/pts/")) throw new IllegalArgumentException("A test PTY is required");
        var context = IGuiceContext.instance();
        context.inject();
        context.getLoadingFinished().toCompletionStage().toCompletableFuture().get(90, TimeUnit.SECONDS);
        var connection = new CerialMasterService().getComPortConnectionDirect(71).await().atMost(Duration.ofSeconds(10));
        var sender = ComPortConnection.getTimedSender(71);
        if (sender == null) throw new IllegalStateException("Cerial Master did not register the timed sender");
        String text = "READ fixture-71";
        var reply = new CompletableFuture<String>();
        try {
            connection.setBaudRate(BaudRate.$9600).setDataBits(DataBits.$8)
                    .setParity(Parity.None).setStopBits(StopBits.$1).setFlowControl(FlowControl.None);
            connection.setComPortRead((data, port) -> {
                reply.complete(new String(data, StandardCharsets.UTF_8).trim());
                sender.complete();
            });
            connection.connect();
            if (!connection.getConnectionPort().isOpen()) throw new IllegalStateException("PTY did not open");
            var result = sender.start(new MessageSpec<>("reading-71", text, new Config(1, 100, 7000)))
                    .await().atMost(Duration.ofSeconds(12));
            if (!("ACK " + text).equals(reply.get(1, TimeUnit.SECONDS)) || !result.id.equals("reading-71")
                    || result.attempts != 1 || result.terminalState != TimedComPortSender.State.Completed) {
                throw new IllegalStateException("Serial response or timed sender result did not match");
            }
        } finally {
            sender.close();
            connection.disconnect();
            connection.onDestroy();
            context.destroy();
        }
        if (connection.getConnectionPort().isOpen()) throw new IllegalStateException("PTY remained open");
        System.out.println("Cerial Master port lifecycle and timed client exchange verified");
    }
}
