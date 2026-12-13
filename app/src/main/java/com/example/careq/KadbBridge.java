package com.example.careq;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import kotlin.coroutines.Continuation;
import kotlin.coroutines.CoroutineContext;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlin.coroutines.intrinsics.IntrinsicsKt;

public final class KadbBridge {

    private static final Object NOT_FOUND = new Object();
    private static final String CUSTOM_DEVICE_LABEL = "Spotify Ads Skipper";

    private KadbBridge() {
    }

    public static void pair(Context context, String host, int port, String pairingCode) throws Exception {
        Context appContext = (context != null) ? context.getApplicationContext() : null;
        Class<?> kadbClass = Class.forName("com.flyfishxu.kadb.Kadb");
        ensureCustomDeviceLabel(kadbClass, appContext);
        invokeKotlinMethod(kadbClass, "pair", appContext, new Object[]{host, port, pairingCode});
    }

    public static int runShell(Context context, String host, int port, String command) throws Exception {
        Context appContext = (context != null) ? context.getApplicationContext() : null;
        Class<?> kadbClass = Class.forName("com.flyfishxu.kadb.Kadb");
        ensureCustomDeviceLabel(kadbClass, appContext);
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

    private static void ensureCustomDeviceLabel(Class<?> kadbClass, Context appContext) {
        if (appContext == null) return;
        invokeInitMethods(kadbClass, appContext);

        boolean updated = patchFilesInDir(appContext.getFilesDir(), CUSTOM_DEVICE_LABEL);
        updated |= patchFilesInDir(appContext.getNoBackupFilesDir(), CUSTOM_DEVICE_LABEL);
        updated |= patchSharedPrefs(appContext, CUSTOM_DEVICE_LABEL);

        // Jika file kunci belum terbentuk, pancing inisialisasi keypair Kadb lebih dulu lalu patch hasilnya
        if (!updated) {
            try {
                Object dummy = invokeKotlinMethod(kadbClass, "create", appContext, new Object[]{"127.0.0.1", 0});
                if (dummy != null) {
                    try {
                        invokeInstance(dummy, "close", appContext, new Object[0]);
                    } catch (Exception ignored) {
                    }
                }
            } catch (Exception ignored) {
            }
            updated |= patchFilesInDir(appContext.getFilesDir(), CUSTOM_DEVICE_LABEL);
            updated |= patchFilesInDir(appContext.getNoBackupFilesDir(), CUSTOM_DEVICE_LABEL);
            updated |= patchSharedPrefs(appContext, CUSTOM_DEVICE_LABEL);
        }

        patchInMemoryKeyPair(kadbClass, null, CUSTOM_DEVICE_LABEL);
        for (Object singleton : getSingletonTargets(kadbClass)) {
            patchInMemoryKeyPair(singleton.getClass(), singleton, CUSTOM_DEVICE_LABEL);
        }

        if (updated) {
            invokeInitMethods(kadbClass, appContext);
        }
    }

    private static void patchInMemoryKeyPair(Class<?> clazz, Object target, String newLabel) {
        for (Field f : clazz.getDeclaredFields()) {
            try {
                f.setAccessible(true);
                Object val = f.get(target);
                if (val == null) continue;
                String typeName = val.getClass().getName();
                if (typeName.endsWith("AdbKeyPair")) {
                    for (Field kf : val.getClass().getDeclaredFields()) {
                        if (kf.getType() == String.class) {
                            kf.setAccessible(true);
                            String str = (String) kf.get(val);
                            if (str != null && str.contains("@Kadb")) {
                                kf.set(val, str.replaceAll("\\S+@Kadb", newLabel));
                            }
                        }
                    }
                    if (!Modifier.isFinal(f.getModifiers())) {
                        f.set(target, null);
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    private static List<Object> getSingletonTargets(Class<?> clazz) {
        List<Object> targets = new ArrayList<>();
        for (String fieldName : new String[]{"INSTANCE", "Companion"}) {
            try {
                Field f = clazz.getField(fieldName);
                f.setAccessible(true);
                Object val = f.get(null);
                if (val != null && !targets.contains(val)) {
                    targets.add(val);
                }
            } catch (Exception ignored) {
            }
        }
        return targets;
    }

    private static void invokeInitMethods(Class<?> kadbClass, Context appContext) {
        try {
            tryInvoke(null, kadbClass, "init", appContext, new Object[]{appContext}, true);
        } catch (Exception ignored) {
        }
        for (Object singleton : getSingletonTargets(kadbClass)) {
            try {
                tryInvoke(singleton, singleton.getClass(), "init", appContext, new Object[]{appContext}, false);
            } catch (Exception ignored) {
            }
        }
    }

    private static boolean patchFilesInDir(File dir, String newLabel) {
        if (dir == null || !dir.exists() || !dir.isDirectory()) return false;
        boolean changed = false;
        File[] files = dir.listFiles();
        if (files == null) return false;

        String modelTag = Build.MODEL + "@Kadb";
        for (File f : files) {
            if (f.isDirectory()) {
                changed |= patchFilesInDir(f, newLabel);
            } else if (f.isFile() && f.length() > 0 && f.length() < 65536) {
                try {
                    String content = readUtf8File(f);
                    if (content.contains("@Kadb") || content.contains(modelTag)) {
                        String replaced = content.replaceAll("\\S+@Kadb", newLabel);
                        if (!replaced.equals(content)) {
                            writeUtf8File(f, replaced);
                            changed = true;
                        }
                    }
                } catch (Exception ignored) {
                }
            }
        }
        return changed;
    }

    private static boolean patchSharedPrefs(Context appContext, String newLabel) {
        boolean changed = false;
        try {
            File prefsDir = new File(appContext.getApplicationInfo().dataDir, "shared_prefs");
            File[] files = prefsDir.listFiles();
            if (files == null) return false;

            for (File f : files) {
                String name = f.getName();
                if (!name.endsWith(".xml")) continue;
                String prefName = name.substring(0, name.length() - 4);
                SharedPreferences sp = appContext.getSharedPreferences(prefName, Context.MODE_PRIVATE);
                Map<String, ?> all = sp.getAll();
                SharedPreferences.Editor editor = null;

                for (Map.Entry<String, ?> entry : all.entrySet()) {
                    Object val = entry.getValue();
                    if (val instanceof String) {
                        String str = (String) val;
                        if (str.contains("@Kadb")) {
                            String replaced = str.replaceAll("\\S+@Kadb", newLabel);
                            if (!replaced.equals(str)) {
                                if (editor == null) editor = sp.edit();
                                editor.putString(entry.getKey(), replaced);
                                changed = true;
                            }
                        }
                    }
                }
                if (editor != null) {
                    editor.apply();
                }
            }
        } catch (Exception ignored) {
        }
        return changed;
    }

    private static String readUtf8File(File file) throws Exception {
        try (FileInputStream fis = new FileInputStream(file);
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[1024];
            int len;
            while ((len = fis.read(buf)) != -1) {
                baos.write(buf, 0, len);
            }
            return new String(baos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void writeUtf8File(File file, String text) throws Exception {
        try (FileOutputStream fos = new FileOutputStream(file, false)) {
            fos.write(text.getBytes(StandardCharsets.UTF_8));
            fos.flush();
        }
    }

    private static Object invokeKotlinMethod(Class<?> clazz, String methodName, Context appContext, Object[] baseArgs) throws Exception {
        Object res = tryInvokeDefault(null, clazz, methodName + "$default", appContext, baseArgs);
        if (res != NOT_FOUND) {
            return res;
        }

        List<Object> singletons = getSingletonTargets(clazz);
        for (Object singleton : singletons) {
            res = tryInvokeDefault(singleton, singleton.getClass(), methodName + "$default", appContext, baseArgs);
            if (res != NOT_FOUND) {
                return res;
            }
        }

        res = tryInvoke(null, clazz, methodName, appContext, baseArgs, true);
        if (res != NOT_FOUND) {
            return res;
        }
        for (Object singleton : singletons) {
            res = tryInvoke(singleton, singleton.getClass(), methodName, appContext, baseArgs, false);
            if (res != NOT_FOUND) {
                return res;
            }
        }
        throw new NoSuchMethodException("Method tidak ditemukan: " + methodName);
    }

    private static Object invokeInstance(Object target, String methodName, Context appContext, Object[] baseArgs) throws Exception {
        for (Class<?> type : getAllTypes(target.getClass())) {
            Object res = tryInvokeDefault(target, type, methodName + "$default", appContext, baseArgs);
            if (res != NOT_FOUND) {
                return res;
            }
        }
        for (Class<?> type : getAllTypes(target.getClass())) {
            Object res = tryInvoke(target, type, methodName, appContext, baseArgs, false);
            if (res != NOT_FOUND) {
                return res;
            }
        }
        throw new NoSuchMethodException("Method instance tidak ditemukan: " + methodName);
    }

    private static List<Class<?>> getAllTypes(Class<?> start) {
        List<Class<?>> result = new ArrayList<>();
        Class<?> curr = start;
        while (curr != null && curr != Object.class) {
            if (!result.contains(curr)) {
                result.add(curr);
            }
            for (Class<?> iface : curr.getInterfaces()) {
                if (!result.contains(iface)) {
                    result.add(iface);
                }
            }
            curr = curr.getSuperclass();
        }
        return result;
    }

    private static List<Method> getAllMethods(Class<?> clazz) {
        List<Method> methods = new ArrayList<>(Arrays.asList(clazz.getMethods()));
        for (Method dm : clazz.getDeclaredMethods()) {
            if (!methods.contains(dm)) {
                methods.add(dm);
            }
        }
        return methods;
    }

    private static Object tryInvokeDefault(Object receiver, Class<?> ownerClass, String defaultName, Context appContext, Object[] baseArgs) throws Exception {
        for (Method m : getAllMethods(ownerClass)) {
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
                    finalArgs[offset + k] = getZeroValue(paramTypes[offset + k]);
                    mask |= (1 << k);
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
                    finalArgs[offset + k] = getZeroValue(paramTypes[offset + k]);
                    mask |= (1 << k);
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

        for (Method m : getAllMethods(clazz)) {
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
            } else if (pt == int.class || pt == Integer.class) {
                finalArgs[i] = 5000;
            } else if (pt == long.class || pt == Long.class) {
                finalArgs[i] = 5000L;
            } else if (pt == boolean.class || pt == Boolean.class) {
                finalArgs[i] = false;
            } else if (Context.class.isAssignableFrom(pt)) {
                finalArgs[i] = appContext;
            } else {
                finalArgs[i] = null;
            }
        }

        return executeMethod(chosen, target, finalArgs, continuation);
    }

    private static Object executeMethod(Method method, Object target, Object[] finalArgs, BlockingContinuation continuation) throws Exception {
        try {
            method.setAccessible(true);
            Object rawResult = method.invoke(target, finalArgs);
            if (continuation != null) {
                if (rawResult == IntrinsicsKt.getCOROUTINE_SUSPENDED()) {
                    return continuation.awaitResult();
                }
                if (rawResult != null && "kotlin.Result$Failure".equals(rawResult.getClass().getName())) {
                    Field exField = rawResult.getClass().getField("exception");
                    exField.setAccessible(true);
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
                    exField.setAccessible(true);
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
