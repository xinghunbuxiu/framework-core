package io.framework.core.plugin;

import io.framework.api.plugin.PluginActivatedEvent;
import io.framework.api.plugin.PluginLifecycle;
import io.framework.api.plugin.PluginServiceExport;
import io.framework.api.plugin.PluginWorker;
import java.util.Collection;
import java.util.List;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.EnableTransactionManagement;

/** Creates an isolated bean container from configuration packaged inside the installed JAR. */
@Component
public final class PluginApplicationFactory {
    private final ApplicationContext parent;
    private final PluginServiceCatalog catalog;
    private final PluginSchemaMigrator migrations;

    public PluginApplicationFactory(
            ApplicationContext parent,
            PluginServiceCatalog catalog,
            PluginSchemaMigrator migrations) {
        this.parent = parent;
        this.catalog = catalog;
        this.migrations = migrations;
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement(proxyTargetClass = true)
    static class Transactions {}

    public PluginApplication open(
            String pluginId, ClassLoader loader, Collection<Class<?>> configurations) {
        migrations.migrate(pluginId, loader);
        if (configurations.isEmpty()) return null;
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.setId("plugin:" + pluginId);
        context.setClassLoader(loader);
        context.setParent(parent);
        try {
            for (Class<?> configuration : configurations) {
                if (configuration.getClassLoader() != loader)
                    throw new PluginLoadException(
                            "Plugin runtime configuration must come from its own JAR");
                context.register(configuration);
            }
            context.register(Transactions.class);
            context.registerBean(
                    "pluginObjectMapper",
                    com.fasterxml.jackson.databind.ObjectMapper.class,
                    () ->
                            new com.fasterxml.jackson.databind.ObjectMapper()
                                    .setTypeFactory(
                                            com.fasterxml.jackson.databind.type.TypeFactory
                                                    .defaultInstance()
                                                    .withCache(
                                                            new com.fasterxml.jackson.databind.util
                                                                    .LRUMap<>(16, 200))
                                                    .withClassLoader(loader))
                                    .registerModule(
                                            new com.fasterxml.jackson.datatype.jdk8.Jdk8Module())
                                    .registerModule(
                                            new com.fasterxml.jackson.datatype.jsr310
                                                    .JavaTimeModule()),
                    definition -> definition.setPrimary(true));
            context.refresh();
            @SuppressWarnings({"unchecked", "rawtypes"})
            List<PluginServiceExport<?>> services =
                    (List)
                            List.copyOf(
                                    context.getBeanFactory()
                                            .getBeansOfType(PluginServiceExport.class)
                                            .values());
            List<PluginLifecycle> hooks =
                    List.copyOf(
                            context.getBeanFactory()
                                    .getBeansOfType(PluginLifecycle.class)
                                    .values());
            AutoCloseable registration = catalog.attach(pluginId, services, hooks);
            return new PluginApplication(pluginId, context, registration);
        } catch (RuntimeException | LinkageError failure) {
            try {
                context.close();
            } catch (RuntimeException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    public static final class PluginApplication implements AutoCloseable {
        private final String pluginId;
        private final AnnotationConfigApplicationContext context;
        private final AutoCloseable registration;

        private PluginApplication(
                String pluginId,
                AnnotationConfigApplicationContext context,
                AutoCloseable registration) {
            this.pluginId = pluginId;
            this.context = context;
            this.registration = registration;
        }

        public void activate() {
            context.publishEvent(new PluginActivatedEvent(pluginId));
        }

        public void quiesce() {
            context.getBeanFactory()
                    .getBeansOfType(PluginWorker.class)
                    .values()
                    .forEach(PluginWorker::quiesce);
        }

        public boolean awaitStopped(java.time.Duration timeout) throws InterruptedException {
            long deadline = System.nanoTime() + timeout.toNanos();
            for (PluginWorker worker :
                    context.getBeanFactory().getBeansOfType(PluginWorker.class).values()) {
                if (!worker.awaitStopped(
                        java.time.Duration.ofNanos(Math.max(0, deadline - System.nanoTime()))))
                    return false;
            }
            return true;
        }

        @Override
        public void close() {
            try {
                context.close();
            } finally {
                try {
                    registration.close();
                } catch (Exception failure) {
                    throw new PluginLoadException("Cannot detach plugin declarations", failure);
                }
            }
        }
    }
}
