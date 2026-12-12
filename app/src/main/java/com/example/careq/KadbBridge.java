package com.example.careq;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import kotlin.coroutines.Continuation;
import kotlin.coroutines.CoroutineContext;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlin.coroutines.intrinsics.IntrinsicsKt;

public final class KadbBridge {

    private static final Object NOT_FOUND = new Object();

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
            Object response = invokeInstance(kadb, "shell", new Object[]{command});
            if (response == null) {
                return -1;
            }
            Object code = invokeInstance(response, "getExitCode", new Object[0]);
            return (code instanceof Number) ? ((Number) code).intValue() : -1;
        } finally {
            try {
                invokeInstance(kadb, "close", new Object[0]);
            } catch (Exception ignored) {
            }
        }
    }

    private static Object invokeStaticOrCompanion(Class<?> clazz, String methodName, Object[] baseArgs) throws Exception {
        Object res = tryInvoke(null, clazz, methodName, baseArgs, true);
        if (res != NOT_FOUND) {
            return res;
        }
        Field companionField = clazz.getField("Companion");
        Object companion = companionField.get(null);
        if (companion != null) {
            res = tryInvoke(companion, companion.getClass(), methodName, baseArgs, false);
            if (res != NOT_FOUND) {
                return res;
            }
        }
        throw new NoSuchMethodException("Method tidak ditemukan: " + methodName);
    }

    private static Object invokeInstance(Object target, String methodName, Object[] baseArgs) throws Exception {
        Object res = tryInvoke(target, target.getClass(), methodName, baseArgs, false);
        if (res != NOT_FOUND) {
            return res;
        }
        throw new NoSuchMethodException("Method instance tidak ditemukan: " + methodName);
    }

    private static Object tryInvoke(Object target, Class<?> clazz, String methodName, Object[] baseArgs, boolean mustBeStatic) throws Exception {
        Method exactSync = null;
        Method exactSuspend = null;
        Method fallbackMatch = null;

        for (Method m : clazz.getMethods()) {
            if (!m.getName().equals(methodName)) continue;
            if (mustBeStatic && !Modifier.isStatic(m.getModifiers())) continue;

            Class<?>[] paramTypes = m.getParameterTypes();
            if (paramTypes.length < baseArgs.length) continue;
            if (!matchesPrefix(paramTypes, baseArgs)) continue;

            if (paramTypes.length == baseArgs.length) {
                exactSync = m;
                break;
            } else if (paramTypes.length == baseArgs.length + 1
                    && Continuation.class.isAssignableFrom(paramTypes[baseArgs.length])) {
                exactSuspend = m;
            } else if (fallbackMatch == null || paramTypes.length < fallbackMatch.getParameterTypes().length) {
                fallbackMatch = m;
            }
        }

        Method chosen = (exactSync != null) ? exactSync : (exactSuspend != null ? exactSuspend : fallbackMatch);
        if (chosen == null) {
            return NOT_FOUND;
        }

        Class<?>[] paramTypes = chosen.getParameterTypes();
        Object[] finalArgs = new Object[paramTypes.length];
        System.arraycopy(baseArgs, 0, finalArgs, 0, baseArgs.length);

        BlockingContinuation continuation = null;
        for (int i = baseArgs.length; i < paramTypes.length; i++) {
            Class<?> pt = paramTypes[i];
            if (Continuation.class.isAssignableFrom(pt)) {
                continuation = new BlockingContinuation();
                finalArgs[i] = continuation;
            } else if (pt == int.class || pt == Integer.class) {
                finalArgs[i] = 5000;
            } else if (pt == long.class || pt == Long.class) {
                finalArgs[i] = 5000L;
            } else if (pt == boolean.class || pt == Boolean.class) {
                finalArgs[i] = false;
            } else {
                finalArgs[i] = null;
            }
        }

        try {
            Object rawResult = chosen.invoke(target, finalArgs);
            if (continuation != null) {
                if (rawResult == IntrinsicsKt.getCOROUTINE_SUSPENDED()) {
                    return continuation.awaitResult();
                }
                if (rawResult != null && "kotlin.Result$Failure".equals(rawResult.getClass().getName())) {
                    Field exField = rawResult.getClass().getField("exception");
                    Throwable t = (Throwable) exField.get(rawResult);
                    if (t instanceof Exception) throw (Exception) t;
                    throw new RuntimeException(t);
                }
            }
            return rawResult;
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getCause();
            if (cause instanceof Exception) {
                throw (Exception) cause;
            }
            throw new RuntimeException(cause);
        }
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

    private static final class BlockingContinuation implements Continuation<Object> {
        private final CountDownLatch latch = new CountDownLatch(1);
        private volatile Object resultValue;
        private volatile Throwable failureThrowable;

        @Override
        public CoroutineContext getContext() {
            return EmptyCoroutineContext.INSTANCE;
        }

        @Override
        public void resumeWith(Object result) {
            if (result != null && "kotlin.Result$Failure".equals(result.getClass().getName())) {
                try {
                    Field exField = result.getClass().getField("exception");
                    failureThrowable = (Throwable) exField.get(result);
                } catch (Throwable t) {
                    failureThrowable = t;
                }
            } else {
                resultValue = result;
            }
            latch.countDown();
        }

        public Object awaitResult() throws Exception {
            if (!latch.await(15, TimeUnit.SECONDS)) {
                throw new RuntimeException("Timeout menunggu respon ADB (15 detik)");
            }
            if (failureThrowable != null) {
                if (failureThrowable instanceof Exception) {
                    throw (Exception) failureThrowable;
                }
                throw new RuntimeException(failureThrowable);
            }
            return resultValue;
        }
    }
}
