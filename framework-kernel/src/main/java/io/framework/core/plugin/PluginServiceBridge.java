package io.framework.core.plugin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.type.TypeFactory;
import com.fasterxml.jackson.databind.util.LRUMap;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.lang.reflect.Type;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Copies version-matched public DTOs across plugin classloaders; no shared business-contract JAR is
 * required.
 */
final class PluginServiceBridge {
    private PluginServiceBridge() {}

    static <T> T create(Class<T> requested, Class<?> exported, Object implementation) {
        if (!requested.isInterface() || !Modifier.isPublic(requested.getModifiers()))
            throw new IllegalArgumentException("Plugin contract must be a public interface");
        Map<Method, Method> methods = new HashMap<>();
        for (Method method : requested.getMethods()) {
            if (Modifier.isStatic(method.getModifiers())) continue;
            Method target =
                    Arrays.stream(exported.getMethods())
                            .filter(candidate -> signature(candidate).equals(signature(method)))
                            .findFirst()
                            .orElseThrow(
                                    () ->
                                            new IllegalStateException(
                                                    "Plugin service signature mismatch"));
            methods.put(method, target);
        }
        ObjectMapper toProvider = mapper(exported.getClassLoader());
        ObjectMapper toConsumer = mapper(requested.getClassLoader());
        Object proxy =
                Proxy.newProxyInstance(
                        requested.getClassLoader(),
                        new Class<?>[] {requested},
                        (self, method, arguments) -> {
                            if (method.getDeclaringClass() == Object.class) {
                                return switch (method.getName()) {
                                    case "toString" ->
                                            "Plugin service bridge: " + requested.getName();
                                    case "hashCode" -> System.identityHashCode(self);
                                    case "equals" -> self == arguments[0];
                                    default ->
                                            throw new IllegalStateException(
                                                    "Unsupported Object method");
                                };
                            }
                            Method target = methods.get(method);
                            Type[] parameterTypes = target.getGenericParameterTypes();
                            Object[] converted =
                                    arguments == null
                                            ? new Object[0]
                                            : new Object[arguments.length];
                            for (int index = 0; index < converted.length; index++) {
                                converted[index] =
                                        Objects.equals(
                                                        parameterTypes[index],
                                                        method.getGenericParameterTypes()[index])
                                                ? arguments[index]
                                                : toProvider.convertValue(
                                                        arguments[index],
                                                        toProvider.constructType(
                                                                parameterTypes[index]));
                            }
                            Object value;
                            try {
                                value = target.invoke(implementation, converted);
                            } catch (InvocationTargetException failure) {
                                throw failure.getCause();
                            }
                            if (method.getReturnType() == void.class) return null;
                            if (Objects.equals(
                                    method.getGenericReturnType(), target.getGenericReturnType()))
                                return value;
                            return toConsumer.convertValue(
                                    value, toConsumer.constructType(method.getGenericReturnType()));
                        });
        return requested.cast(proxy);
    }

    private static String signature(Method method) {
        return method.getName()
                + Arrays.toString(method.getGenericParameterTypes())
                + ":"
                + method.getGenericReturnType().getTypeName();
    }

    private static ObjectMapper mapper(ClassLoader loader) {
        // Install the isolated cache first: replacing the factory after Jdk8Module would lose its
        // type modifiers.
        return new ObjectMapper()
                .setTypeFactory(
                        TypeFactory.defaultInstance()
                                .withCache(new LRUMap<>(16, 200))
                                .withClassLoader(loader))
                .registerModule(new com.fasterxml.jackson.datatype.jdk8.Jdk8Module())
                .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());
    }
}
