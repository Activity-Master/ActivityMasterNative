package com.guicedee.activitymaster.nativeimage;

import com.guicedee.activitymaster.mail.implementations.MailTransportService;
import com.guicedee.activitymaster.mail.servers.LocalMailServer;
import com.guicedee.activitymaster.mail.services.dto.MailMessage;
import io.vertx.core.Vertx;
import java.time.Duration;

final class MailCheck {
    static void send(int port) throws java.util.concurrent.TimeoutException {
        var vertx = Vertx.vertx();
        try {
            var server = new LocalMailServer().withSmtpPort(port).setHostname("127.0.0.1");
            var message = new MailMessage().from("Fixture", "sender@example.test")
                    .addTo("Recipient", "recipient@example.test")
                    .setSubject("Activity Master native SMTP")
                    .setTextBody("Delivered by MailTransportService");
            var id = new MailTransportService(vertx).send(server, message).await().atMost(Duration.ofSeconds(20));
            if (id == null || id.isBlank()) throw new IllegalStateException("SMTP returned no message ID");
            System.out.println("MailMaster SMTP accepted " + id);
        } finally {
            vertx.close().await(Duration.ofSeconds(15));
        }
    }
}
