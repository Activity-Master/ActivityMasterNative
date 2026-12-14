package com.guicedee.activitymaster.nativeimage;

import com.guicedee.activitymaster.fsdm.db.entities.enterprise.Enterprise;
import com.guicedee.activitymaster.fsdm.db.entities.systems.Systems;
import com.guicedee.activitymaster.fsdm.encryption.EnterpriseDataKey;
import com.guicedee.activitymaster.fsdm.encryption.EnterpriseKeyStore;
import com.guicedee.activitymaster.geography.GeographyService;
import com.guicedee.activitymaster.geography.services.enumerations.GeographyClassifications;
import com.guicedee.persistence.implementations.PersistenceDescriptorParser;
import io.smallrye.mutiny.Uni;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.BootstrapServiceRegistryBuilder;
import org.hibernate.boot.registry.classloading.internal.ClassLoaderServiceImpl;
import org.hibernate.service.spi.ServiceContributor;
import com.guicedee.persistence.implementations.VertxServiceContributor;
import org.hibernate.bytecode.internal.none.BytecodeProviderImpl;
import org.hibernate.bytecode.spi.BytecodeProvider;
import org.hibernate.reactive.mutiny.Mutiny;
import org.hibernate.reactive.provider.ReactiveServiceRegistryBuilder;

import java.io.IOException;
import java.time.Duration;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

public final class Main {
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final UUID ENTERPRISE_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private Main() {}

    public static void main(String[] args) throws IOException, java.util.concurrent.TimeoutException {
        if (args.length == 2 && "--smtp".equals(args[0])) {
            MailCheck.send(Integer.parseInt(args[1]));
            return;
        }
        PublishingChecks.run();
        if (args.length == 1 && "--publishing".equals(args[0])) return;
        ProductChecks.run();
        checkPersistenceDescriptor();
        // The standalone fixture owns its Vert.x lifecycle. The Guiced contributor uses
        // the Vert.x singleton started by a full Guiced application.
        var loader = new ClassLoaderServiceImpl() {
            @Override
            public <S> Collection<S> loadJavaServices(Class<S> contract) {
                var services = super.loadJavaServices(contract);
                if (contract == ServiceContributor.class) {
                    return services.stream().filter(service -> !(service instanceof VertxServiceContributor)).toList();
                }
                return services;
            }
        };
        var bootstrap = new BootstrapServiceRegistryBuilder().applyClassLoaderService(loader).enableAutoClose().build();
        var registry = new ReactiveServiceRegistryBuilder(bootstrap)
                .applySetting("jakarta.persistence.jdbc.url", requiredEnvironment("AM_POSTGRES_URL"))
                .applySetting("jakarta.persistence.jdbc.user", requiredEnvironment("AM_POSTGRES_USER"))
                .applySetting("jakarta.persistence.jdbc.password", requiredEnvironment("AM_POSTGRES_PASSWORD"))
                .applySetting("hibernate.dialect", "org.hibernate.dialect.PostgreSQLDialect")
                .applySetting("hibernate.boot.allow_jdbc_metadata_access", false)
                .applySetting("jakarta.persistence.validation.mode", "none")
                .applySetting(org.hibernate.cfg.AccessorSettings.ACCESSOR_STRATEGY, "reflection")
                .addService(BytecodeProvider.class, new BytecodeProviderImpl())
                .build();

        try (var factory = new MetadataSources(registry).buildMetadata().buildSessionFactory()) {
            var reactive = factory.unwrap(Mutiny.SessionFactory.class);
            checkCore(reactive);
            checkGeography(reactive);
        } finally {
            ReactiveServiceRegistryBuilder.destroy(registry);
        }
        System.out.println("ActivityMaster Core and Geography PostgreSQL queries passed");
    }

    private static void checkPersistenceDescriptor() throws IOException {
        var descriptors = Main.class.getClassLoader().getResources("META-INF/persistence.xml");
        var units = PersistenceDescriptorParser.parse(Collections.list(descriptors), ignored -> {
            throw new IllegalStateException("Packaged persistence descriptor selected the Hibernate XML fallback");
        });
        var unit = units.get("ActivityMaster");
        if (unit == null || !unit.getManagedClassNames().contains(
                "com.guicedee.activitymaster.fsdm.transactions.Transaction")) {
            throw new IllegalStateException("Packaged ActivityMaster transaction mapping is missing");
        }
        System.out.println("ActivityMaster persistence descriptor parsed with the streaming parser");
    }

    private static void checkCore(Mutiny.SessionFactory factory) {
        var store = new EnterpriseKeyStore();
        var fixture = new EnterpriseDataKey("smoke-key", ENTERPRISE_ID, "fixture", "fixture", true);
        var rows = factory.withStatelessTransaction((session, transaction) -> {
                    transaction.markForRollback();
                    return session.createNativeQuery("create schema security")
                            .executeUpdate()
                            .chain(() -> session.createNativeQuery("""
                            create table security.enterpriseencryptionkey (
                                keyid text primary key, enterpriseid uuid not null, keyreference text not null,
                                wrappedkey text not null, active boolean not null
                            )
                            """).executeUpdate())
                            .chain(() -> store.insert(session, fixture))
                            .chain(() -> store.load(session, ENTERPRISE_ID));
                })
                .await()
                .atMost(TIMEOUT);
        if (rows.size() != 1
                || !fixture.getId().equals(rows.getFirst().getId())
                || !rows.getFirst().isActive()) {
            throw new IllegalStateException("ActivityMaster Core returned an unexpected fixture row");
        }
    }

    private static void checkGeography(Mutiny.SessionFactory factory) {
        var system = new Systems().setEnterpriseID(new Enterprise(ENTERPRISE_ID, "Smoke", "Smoke"));
        var service = new GeographyService();
        var places = factory.withStatelessTransaction((session, transaction) -> {
                    transaction.markForRollback();
                    return geographyFixture(
                                    sql -> session.createNativeQuery(sql).executeUpdate())
                            .chain(() -> session.createNativeQuery("""
                            insert into classification.classification values (1, :country, :enterprise), (2, :town, :enterprise)
                            """)
                                    .setParameter("country", GeographyClassifications.Country.toString())
                                    .setParameter("town", GeographyClassifications.Town.toString())
                                    .setParameter("enterprise", ENTERPRISE_ID)
                                    .executeUpdate())
                            .chain(() -> session.createNativeQuery("""
                            insert into geography.geography values
                                (1, 'ZA', 1, 1, :enterprise, '-infinity', 'infinity'),
                                (2, 'Cape Town', 2, 1, :enterprise, '-infinity', 'infinity'),
                                (3, 'Cape Decoy', 2, 2, :enterprise, '-infinity', 'infinity'),
                                (4, 'Cape Unlinked', 2, 1, :enterprise, '-infinity', 'infinity')
                            """)
                                    .setParameter("enterprise", ENTERPRISE_ID)
                                    .executeUpdate())
                            .chain(() -> session.createNativeQuery("""
                            insert into geography.geographyxgeography values
                                (1, 2, :enterprise, '-infinity', 'infinity'),
                                (1, 3, :enterprise, '-infinity', 'infinity')
                            """)
                                    .setParameter("enterprise", ENTERPRISE_ID)
                                    .executeUpdate())
                            .chain(() -> service.searchPlaces(session, "ZA", "cape", 10, system));
                })
                .await()
                .atMost(TIMEOUT);
        if (!places.equals(List.of("Cape Town"))) {
            throw new IllegalStateException("Geography returned unexpected places: " + places);
        }
    }

    private static Uni<Integer> geographyFixture(Function<String, Uni<Integer>> execute) {
        var statements = List.of(
                "create schema dbo",
                "create schema classification",
                "create schema geography",
                "create table dbo.activeflag (activeflagid integer primary key, allowaccess integer not null)",
                "insert into dbo.activeflag values (1, 1), (2, 0)",
                """
                create table classification.classification (
                    classificationid integer primary key, classificationname text not null, enterpriseid uuid not null
                )
                """,
                """
                create table geography.geography (
                    geographyid integer primary key, geographyname text not null, classificationid integer not null,
                    activeflagid integer not null, enterpriseid uuid not null,
                    effectivefromdate timestamptz not null, effectivetodate timestamptz not null
                )
                """,
                """
                create table geography.geographyxgeography (
                    parentgeographyid integer not null, childgeographyid integer not null, enterpriseid uuid not null,
                    effectivefromdate timestamptz not null, effectivetodate timestamptz not null
                )
                """);
        Uni<Integer> chain = Uni.createFrom().item(0);
        for (String statement : statements) {
            chain = chain.chain(() -> execute.apply(statement));
        }
        return chain;
    }

    private static String requiredEnvironment(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Set " + name + " before running the smoke test");
        }
        return value;
    }
}
