package com.example.careq;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

public final class KadbBridge {

    private static final Object VOID_NOT_FOUND = new Object();

    private KadbBridge() {
    }

    public static void pair(String host, int port, String pairingCode) throws Exception {
        Class<?> kadbClass = Class.forName("com.flyfishxu.kadb.Kadb");
        invokeStaticOrCompanion(kadbClass, "pair", new Object[]{host, port, pairingCode});
    }

    public static int runShell(String host, int port, String command) throws Exception {
        Class<?> kadbClass = Class.forName("com.flyfishxu.kadb.Kadb");
        Object kadb = invokeStaticOrCompanion(kadbClass, "create", new Object[]{host, port});
        if (kadb == null) {
            throw new IllegalStateException("Gagal membuat koneksi Kadb");
        }
        try {
            Method shellMethod = kadb.getClass().getMethod("shell", String.class);
            Object response = shellMethod.invoke(kadb, command);
            if (response == null) {
                return -1;
            }
            Method exitCodeMethod = response.getClass().getMethod("getExitCode");
            Object code = exitCodeMethod.invoke(response);
            return (code instanceof Number) ? ((Number) code).intValue() : -1;
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getCause();
            if (cause instanceof Exception) {
                throw (Exception) cause;
            }
            throw new RuntimeException(cause);
        } finally {
            try {
                Method closeMethod = kadb.getClass().getMethod("close");
                closeMethod.invoke(kadb);
            } catch (Exception ignored) {
            }
        }
    }

    private static Object invokeStaticOrCompanion(Class<?> clazz, String methodName, Object[] baseArgs) throws Exception {
        try {
            Object res = tryInvoke(null, clazz, methodName, baseArgs, true);
            if (res != VOID_NOT_FOUND) {
                return res;
            }
            Field companionField = clazz.getField("Companion");
            Object companion = companionField.get(null);
            if (companion != null) {
                res = tryInvoke(companion, companion.getClass(), methodName, baseArgs, false);
                if (res != VOID_NOT_FOUND) {
                    return res;
                }
            }
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getCause();
            if (cause instanceof Exception) {
                throw (Exception) cause;
            }
            throw new RuntimeException(cause);
        }
        throw new NoSuchMethodException("Method tidak ditemukan: " + methodName);
    }

    private static Object tryInvoke(Object target, Class<?> clazz, String methodName, Object[] baseArgs, boolean mustBeStatic) throws Exception {
        Method bestMatch = null;
        for (Method m : clazz.getMethods()) {
            if (!m.getName().equals(methodName)) continue;
            if (mustBeStatic && !Modifier.isStatic(m.getModifiers())) continue;
            Class<?>[] paramTypes = m.getParameterTypes();
            if (paramTypes.length < baseArgs.length) continue;
            if (!matchesPrefix(paramTypes, baseArgs)) continue;
            if (bestMatch == null || paramTypes.length < bestMatch.getParameterTypes().length) {
                bestMatch = m;
            }
        }
        if (bestMatch == null) {
            return VOID_NOT_FOUND;
        }
        Class<?>[] paramTypes = bestMatch.getParameterTypes();
        Object[] finalArgs = new Object[paramTypes.length];
        System.arraycopy(baseArgs, 0, finalArgs, 0, baseArgs.length);
        for (int i = baseArgs.length; i < paramTypes.length; i++) {
            if (paramTypes[i] == int.class || paramTypes[i] == Integer.class) {
                finalArgs[i] = 5000;
            } else if (paramTypes[i] == long.class || paramTypes[i] == Long.class) {
                finalArgs[i] = 5000L;
            } else if (paramTypes[i] == boolean.class || paramTypes[i] == Boolean.class) {
                finalArgs[i] = false;
            } else {
                finalArgs[i] = null;
            }
        }
        return bestMatch.invoke(target, finalArgs);
    }

    private static boolean matchesPrefix(Class<?>[] paramTypes, Object[] args) {
        for (int i = 0; i < args.length; i++) {
            Object arg = args[i];
            Class<?> pt = paramTypes[i];
            if (arg == null) continue;
            if (pt == int.class && arg instanceof Integer) continue;
            if (pt == long.class && arg instanceof Long) continue;
            if (pt == boolean.class && arg instanceof Boolean) continue;
            if (!pt.isAssignableFrom(arg.getClass())) {
                return false;
            }
        }
        return true;
    }
}
