package com.guicedee.activitymaster.nativeimage;

import com.guicedee.activitymaster.geography.flags.CountryFlagCatalog;
import com.guicedee.activitymaster.seo.SeoDocumentCodec;
import com.guicedee.activitymaster.seo.SeoRenderer;
import com.guicedee.activitymaster.seo.services.SeoSnapshot;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

final class PublishingChecks {
    static void run() {
        var catalog = new CountryFlagCatalog();
        byte[] png = catalog.image("ZA");
        byte[] signature = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};
        if (png == null || png.length < 33 || !Arrays.equals(Arrays.copyOf(png, 8), signature)
                || !Arrays.equals(png, catalog.image("za")) || catalog.image("ZZ") != null) {
            throw new AssertionError("Expected the South African PNG and no substitute for ZZ");
        }
        System.out.println("Country flag ZA verified; ZZ has no asset");

        String fixture = """
                {"version":1,"site":{"host":"catalog.example","baseUrl":"https://catalog.example","defaultLocale":"en"},
                 "robots":{"groups":[{"agents":["*"],"disallow":["/private/"]}],"announceSitemap":true},
                 "pages":[{"path":"/books","title":"Books"},{"path":"/private/","includeInSitemap":false}]}
                """;
        var file = SeoDocumentCodec.decode("catalog.example", fixture.getBytes(StandardCharsets.UTF_8));
        var snapshot = SeoSnapshot.of(file, List.of());
        String sitemap = SeoRenderer.sitemap(snapshot, 1);
        String robots = SeoRenderer.robots(snapshot);
        if (!robots.contains("Disallow: /private/") || !robots.contains("Sitemap: https://catalog.example/")
                || !sitemap.contains("<loc>https://catalog.example/books</loc>") || sitemap.contains("/private/")
                || !sitemap.equals(SeoRenderer.sitemap(snapshot, 1))) {
            throw new AssertionError("Unexpected rendered SEO output: " + robots + " " + sitemap);
        }
        System.out.println("SEO robots rules and sitemap verified");
    }
}
