package com.example.careq;

import android.content.Context;
import java.io.File;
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

    public static void pair(Context context, String host, int port, String pairingCode) throws Exception {
        Context appContext = (context != null) ? context.getApplicationContext() : null;
        Class<?> kadbClass = Class.forName("com.flyfishxu.kadb.Kadb");
        tryInitKadb(kadbClass, appContext);
        invokeKotlinMethod(kadbClass, "pair", appContext, new Object[]{host, port, pairingCode});
    }

    public static int runShell(Context context, String host, int port, String command) throws Exception {
        Context appContext = (context != null) ? context.getApplicationContext() : null;
        Class<?> kadbClass = Class.forName("com.flyfishxu.kadb.Kadb");
        tryInitKadb(kadbClass, appContext);
        Object kadb = invokeKotlinMethod(kadbClass, "create", appContext, new Object[]{host, port});
        if (kadb == null) {
            throw new IllegalStateException("Gagal membuat koneksi Kadb");
        }
        try {
            Object response = invokeInstance(kadb, "shell", appContext, new Object[]{command});
            if (response == null) {
                return -1;
            }
            Object code = invokeInstance(response, "getExitCode", appContext, new Object[0]);
            return (code instanceof Number) ? ((Number) code).intValue() : -1;
        } finally {
            try {
                invokeInstance(kadb, "close", appContext, new Object[0]);
            } catch (Exception ignored) {
            }
        }
    }

    private static void tryInitKadb(Class<?> kadbClass, Context appContext) {
        if (appContext == null) return;
        try {
            tryInvoke(null, kadbClass, "init", appContext, new Object[]{appContext}, true);
        } catch (Exception ignored) {
        }
        try {
            Field companionField = kadbClass.getField("Companion");
            Object companion = companionField.get(null);
            if (companion != null) {
                tryInvoke(companion, companion.getClass(), "init", appContext, new Object[]{appContext}, false);
            }
        } catch (Exception ignored) {
        }
    }

    private static Object invokeKotlinMethod(Class<?> clazz, String methodName, Context appContext, Object[] baseArgs) throws Exception {
        Object res = tryInvokeDefault(null, clazz, methodName + "$default", appContext, baseArgs);
        if (res != NOT_FOUND) {
            return res;
        }

        Object companion = null;
        try {
            Field companionField = clazz.getField("Companion");
            companion = companionField.get(null);
        } catch (Exception ignored) {
        }

        if (companion != null) {
            res = tryInvokeDefault(companion, companion.getClass(), methodName + "$default", appContext, baseArgs);
            if (res != NOT_FOUND) {
                return res;
            }
        }

        res = tryInvoke(null, clazz, methodName, appContext, baseArgs, true);
        if (res != NOT_FOUND) {
            return res;
        }
        if (companion != null) {
            res = tryInvoke(companion, companion.getClass(), methodName, appContext, baseArgs, false);
            if (res != NOT_FOUND) {
                return res;
            }
        }
        throw new NoSuchMethodException("Method tidak ditemukan: " + methodName);
    }

    private static Object invokeInstance(Object target, String methodName, Context appContext, Object[] baseArgs) throws Exception {
        Object res = tryInvoke(target, target.getClass(), methodName, appContext, baseArgs, false);
        if (res != NOT_FOUND) {
            return res;
        }
        throw new NoSuchMethodException("Method instance tidak ditemukan: " + methodName);
    }

    private static Object tryInvokeDefault(Object receiver, Class<?> ownerClass, String defaultName, Context appContext, Object[] baseArgs) throws Exception {
        for (Method m : ownerClass.getMethods()) {
            if (!m.getName().equals(defaultName)) continue;
            if (!Modifier.isStatic(m.getModifiers())) continue;

            Class<?>[] paramTypes = m.getParameterTypes();
            int offset = (receiver != null) ? 1 : 0;
            if (receiver != null && (paramTypes.length < 1 || !paramTypes[0].isInstance(receiver))) {
                continue;
            }

            if (paramTypes.length < offset + 2) continue;
            int markerIdx = paramTypes.length - 1;
            int maskIdx = paramTypes.length - 2;
            if (paramTypes[maskIdx] != int.class || paramTypes[markerIdx] != Object.class) continue;

            // Di bytecode Kotlin suspend $default, Continuation berada tepat sebelum $mask dan $handler
            boolean hasCont = (maskIdx - 1 >= offset)
                    && Continuation.class.isAssignableFrom(paramTypes[maskIdx - 1]);
            int contIdx = hasCont ? (maskIdx - 1) : -1;
            int kotlinParamEnd = hasCont ? contIdx : maskIdx;
            int kotlinParamCount = kotlinParamEnd - offset;

            Object[] finalArgs = new Object[paramTypes.length];
            if (receiver != null) {
                finalArgs[0] = receiver;
            }

            int mask = 0;
            boolean matched = false;

            if (kotlinParamCount >= baseArgs.length && matchesSlice(paramTypes, offset, baseArgs)) {
                for (int k = 0; k < baseArgs.length; k++) {
                    finalArgs[offset + k] = baseArgs[k];
                }
                for (int k = baseArgs.length; k < kotlinParamCount; k++) {
                    Object customVal = resolveCustomParam(paramTypes[offset + k], appContext);
                    if (customVal != null) {
                        finalArgs[offset + k] = customVal;
                    } else {
                        finalArgs[offset + k] = getZeroValue(paramTypes[offset + k]);
                        mask |= (1 << k);
                    }
                }
                matched = true;
            } else if (kotlinParamCount >= baseArgs.length + 1
                    && Context.class.isAssignableFrom(paramTypes[offset])
                    && matchesSlice(paramTypes, offset + 1, baseArgs)) {
                finalArgs[offset] = appContext;
                for (int k = 0; k < baseArgs.length; k++) {
                    finalArgs[offset + 1 + k] = baseArgs[k];
                }
                for (int k = baseArgs.length + 1; k < kotlinParamCount; k++) {
                    Object customVal = resolveCustomParam(paramTypes[offset + k], appContext);
                    if (customVal != null) {
                        finalArgs[offset + k] = customVal;
                    } else {
                        finalArgs[offset + k] = getZeroValue(paramTypes[offset + k]);
                        mask |= (1 << k);
                    }
                }
                matched = true;
            }

            if (!matched) continue;

            BlockingContinuation continuation = null;
            if (hasCont) {
                continuation = new BlockingContinuation();
                finalArgs[contIdx] = continuation;
            }

            finalArgs[maskIdx] = mask;
            finalArgs[markerIdx] = null;

            return executeMethod(m, null, finalArgs, continuation);
        }
        return NOT_FOUND;
    }

    private static Object tryInvoke(Object target, Class<?> clazz, String methodName, Context appContext, Object[] baseArgs, boolean mustBeStatic) throws Exception {
        Method chosen = null;
        boolean prependContext = false;

        for (Method m : clazz.getMethods()) {
            if (!m.getName().equals(methodName)) continue;
            if (mustBeStatic && !Modifier.isStatic(m.getModifiers())) continue;

            Class<?>[] paramTypes = m.getParameterTypes();
            if (paramTypes.length >= baseArgs.length && matchesSlice(paramTypes, 0, baseArgs)) {
                if (chosen == null || paramTypes.length < chosen.getParameterTypes().length) {
                    chosen = m;
                    prependContext = false;
                }
            } else if (paramTypes.length >= baseArgs.length + 1
                    && Context.class.isAssignableFrom(paramTypes[0])
                    && matchesSlice(paramTypes, 1, baseArgs)) {
                if (chosen == null || paramTypes.length < chosen.getParameterTypes().length) {
                    chosen = m;
                    prependContext = true;
                }
            }
        }

        if (chosen == null) {
            return NOT_FOUND;
        }

        Class<?>[] paramTypes = chosen.getParameterTypes();
        Object[] finalArgs = new Object[paramTypes.length];
        int startIdx = 0;
        if (prependContext) {
            finalArgs[0] = appContext;
            startIdx = 1;
        }
        System.arraycopy(baseArgs, 0, finalArgs, startIdx, baseArgs.length);

        BlockingContinuation continuation = null;
        for (int i = startIdx + baseArgs.length; i < paramTypes.length; i++) {
            Class<?> pt = paramTypes[i];
            if (Continuation.class.isAssignableFrom(pt)) {
                continuation = new BlockingContinuation();
                finalArgs[i] = continuation;
            } else {
                finalArgs[i] = resolveCustomParam(pt, appContext);
            }
        }

        return executeMethod(chosen, target, finalArgs, continuation);
    }

    private static Object executeMethod(Method method, Object target, Object[] finalArgs, BlockingContinuation continuation) throws Exception {
        try {
            Object rawResult = method.invoke(target, finalArgs);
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

    private static Object resolveCustomParam(Class<?> pt, Context appContext) {
        if (pt == int.class || pt == Integer.class) return 5000;
        if (pt == long.class || pt == Long.class) return 5000L;
        if (pt == boolean.class || pt == Boolean.class) return false;
        if (Context.class.isAssignableFrom(pt)) return appContext;

        if (appContext != null && pt.getName().endsWith("AdbKeyPair")) {
            try {
                File priv = new File(appContext.getFilesDir(), "adbkey");
                File pub = new File(appContext.getFilesDir(), "adbkey.pub");
                if (priv.exists() && pub.exists()) {
                    Object kp = callFactory(pt, "read", new Object[]{priv, pub});
                    if (kp != null) return kp;
                }
                Object kp = callFactory(pt, "generate", new Object[]{priv, pub});
                if (kp != null) return kp;
                kp = callFactory(pt, "generate", new Object[0]);
                if (kp != null) return kp;
                try {
                    return pt.getConstructor(File.class, File.class).newInstance(priv, pub);
                } catch (Exception ignored) {
                }
                return pt.getConstructor().newInstance();
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static Object callFactory(Class<?> clazz, String name, Object[] args) {
        try {
            Object res = tryInvoke(null, clazz, name, null, args, true);
            if (res != NOT_FOUND && res != null) return res;
        } catch (Exception ignored) {
        }
        try {
            Field f = clazz.getField("Companion");
            Object comp = f.get(null);
            if (comp != null) {
                Object res = tryInvoke(comp, comp.getClass(), name, null, args, false);
                if (res != NOT_FOUND && res != null) return res;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static Object getZeroValue(Class<?> pt) {
        if (pt == int.class) return 0;
        if (pt == long.class) return 0L;
        if (pt == boolean.class) return false;
        if (pt == float.class) return 0f;
        if (pt == double.class) return 0d;
        return null;
    }

    private static boolean matchesSlice(Class<?>[] paramTypes, int startIdx, Object[] args) {
        if (paramTypes.length < startIdx + args.length) return false;
        for (int i = 0; i < args.length; i++) {
            Object arg = args[i];
            Class<?> pt = paramTypes[startIdx + i];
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
