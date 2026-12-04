package com.guicedee.activitymaster.nativeimage;

import com.guicedee.activitymaster.fsdm.client.services.rest.PivotEntry;
import com.guicedee.activitymaster.fsdm.client.services.rest.arrangements.ArrangementPivotRequest;
import com.guicedee.activitymaster.fsdm.client.services.rest.arrangements.ArrangementPivotResponse;
import com.guicedee.activitymaster.imagemaster.ImageService;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

final class ProductChecks {
    static void run() {
        checkClient();
        checkImage();
    }

    private static void checkClient() {
        var mapper = JsonMapper.builder().build();
        var id = UUID.fromString("00000000-0000-0000-0000-000000000041");
        var request = mapper.readValue(
                "{\"arrangementId\":\"" + id + "\",\"classifications\":[\"Status\"]}", ArrangementPivotRequest.class);
        if (!id.equals(request.arrangementId) || !List.of("Status").equals(request.classifications)
                || mapper.readTree(mapper.writeValueAsString(request)).has("types")) {
            throw new AssertionError("Unexpected client pivot request");
        }
        var status = new PivotEntry();
        status.value = "In progress";
        var response = new ArrangementPivotResponse();
        response.arrangementId = request.arrangementId;
        response.classifications = List.of(status);
        var copy = mapper.readValue(mapper.writeValueAsBytes(response), ArrangementPivotResponse.class);
        if (!id.equals(copy.arrangementId) || copy.classifications.size() != 1
                || !"In progress".equals(copy.classifications.getFirst().value) || copy.types != null) {
            throw new AssertionError("Unexpected client pivot response");
        }
        System.out.println("ActivityMaster client request and response verified");
    }

    private static void checkImage() {
        System.setProperty("java.awt.headless", "true");
        var service = new ImageService();
        var source = new BufferedImage(64, 32, BufferedImage.TYPE_INT_RGB);
        int blue = 0xff2244bb;
        for (int y = 0; y < source.getHeight(); y++) {
            for (int x = 0; x < source.getWidth(); x++) source.setRGB(x, y, blue);
        }
        var original = service.toBytes(source, "png");
        var scaled = service.toBufferedImage(service.optimize(original, 16, 16, "png"));
        if (scaled == null || scaled.getWidth() != 16 || scaled.getHeight() != 8 || scaled.getRGB(8, 4) != blue) {
            throw new AssertionError("ImageMaster changed the PNG aspect ratio or pixel colour");
        }
        System.out.println("ImageMaster PNG dimensions and pixels verified");
    }
}
