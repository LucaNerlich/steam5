package org.steam5.testsupport;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

/** Builds Spring Data projection interfaces without Mockito stubbing boilerplate. */
public final class Projections {

    private Projections() {
    }

    public static <T> T of(Class<T> type, Object... propertyValues) {
        final Map<String, Object> values = new HashMap<>();
        for (int i = 0; i < propertyValues.length; i += 2) {
            values.put((String) propertyValues[i], propertyValues[i + 1]);
        }
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "toString" -> {
                    return type.getSimpleName() + values;
                }
                case "hashCode" -> {
                    return System.identityHashCode(proxy);
                }
                case "equals" -> {
                    return proxy == args[0];
                }
                default -> {
                    final String name = method.getName();
                    String property = name.startsWith("get")
                            ? Character.toLowerCase(name.charAt(3)) + name.substring(4)
                            : name;
                    final Object value = values.get(property);
                    if (value != null || !method.getReturnType().isPrimitive()) {
                        return value;
                    }
                    final Class<?> returnType = method.getReturnType();
                    if (returnType == boolean.class) return false;
                    if (returnType == long.class) return 0L;
                    if (returnType == int.class) return 0;
                    if (returnType == double.class) return 0d;
                    return 0;
                }
            }
        }));
    }
}
