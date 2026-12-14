package io.github.finkkk.unboundtweaks.space;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import me.moltea.unbound.space.station.own.OwnStation;
import me.moltea.unbound.space.station.own.OwnSurvey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * 封装对 Unbound 包内私有类型 {@code OwnSurvey$Scan}、{@code OwnSurvey$Result}、{@code OwnSurvey$Part} 的反射桥接。
 * <p>
 * 所有反射句柄在首次使用时一次性解析并缓存，避免在服务端每 tick 扫描过程中产生反射查找开销。
 */
final class UnboundSurveyBridge {
    private static volatile Handles handles;

    private UnboundSurveyBridge() {}

    static ScanHandle startWholeScan(ServerLevel spaceLevel, OwnStation station) {
        Handles h = resolve();
        try {
            Object scan = h.scanCtor.newInstance(spaceLevel, station, null);
            return new ScanHandle(h, scan);
        } catch (ReflectiveOperationException e) {
            throw unwrap(e);
        }
    }

    static List<PartEntry> parts(OwnStation station) {
        Handles h = resolve();
        try {
            List<?> raw = (List<?>) h.partsMethod.invoke(null, station);
            List<PartEntry> out = new ArrayList<>(raw.size());
            for (Object part : raw) {
                String name = (String) h.partNameMethod.invoke(part);
                String module = (String) h.partModuleMethod.invoke(part);
                out.add(new PartEntry(name, module));
            }
            return out;
        } catch (ReflectiveOperationException e) {
            throw unwrap(e);
        }
    }

    private static Handles resolve() {
        Handles current = handles;
        if (current != null) {
            return current;
        }
        synchronized (UnboundSurveyBridge.class) {
            current = handles;
            if (current != null) {
                return current;
            }
            try {
                ClassLoader cl = OwnSurvey.class.getClassLoader();
                Class<?> scanClass = Class.forName("me.moltea.unbound.space.station.own.OwnSurvey$Scan", false, cl);
                Class<?> resultClass = Class.forName("me.moltea.unbound.space.station.own.OwnSurvey$Result", false, cl);
                Class<?> partClass = Class.forName("me.moltea.unbound.space.station.own.OwnSurvey$Part", false, cl);

                Constructor<?> scanCtor = scanClass.getDeclaredConstructor(
                        ServerLevel.class, OwnStation.class, String.class);
                scanCtor.setAccessible(true);

                Method boxMethod = scanClass.getDeclaredMethod("box");
                boxMethod.setAccessible(true);

                Method advanceMethod = scanClass.getDeclaredMethod("advance");
                advanceMethod.setAccessible(true);

                Method resultMethod = scanClass.getDeclaredMethod("result");
                resultMethod.setAccessible(true);

                Method checkMethod = scanClass.getDeclaredMethod("check");
                checkMethod.setAccessible(true);

                Field missingField = resultClass.getDeclaredField("missing");
                missingField.setAccessible(true);

                Field foreignField = resultClass.getDeclaredField("foreign");
                foreignField.setAccessible(true);

                Field loadsField = resultClass.getDeclaredField("loads");
                loadsField.setAccessible(true);

                Field yardBusyField = resultClass.getDeclaredField("yardBusy");
                yardBusyField.setAccessible(true);

                Field yardStoredField = resultClass.getDeclaredField("yardStored");
                yardStoredField.setAccessible(true);

                Method partsMethod = OwnSurvey.class.getDeclaredMethod("parts", OwnStation.class);
                partsMethod.setAccessible(true);

                Method partNameMethod = partClass.getDeclaredMethod("name");
                partNameMethod.setAccessible(true);

                Method partModuleMethod = partClass.getDeclaredMethod("module");
                partModuleMethod.setAccessible(true);

                Handles resolved = new Handles(
                        scanCtor, boxMethod, advanceMethod, resultMethod, checkMethod,
                        missingField, foreignField, loadsField, yardBusyField, yardStoredField,
                        partsMethod, partNameMethod, partModuleMethod
                );
                handles = resolved;
                return resolved;
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Failed to initialize Unbound OwnSurvey bridge", e);
            }
        }
    }

    private static RuntimeException unwrap(ReflectiveOperationException e) {
        if (e instanceof InvocationTargetException ite && ite.getCause() instanceof RuntimeException re) {
            return re;
        }
        return new IllegalStateException("Unbound OwnSurvey invocation failed", e);
    }

    record PartEntry(String name, String module) {}

    record SurveyResult(
            Map<Block, Integer> missing,
            Map<Block, Integer> foreign,
            Map<Block, int[]> loads,
            boolean yardBusy,
            int yardStored
    ) {}

    static final class ScanHandle {
        private final Handles h;
        private final Object scan;

        private ScanHandle(Handles h, Object scan) {
            this.h = h;
            this.scan = scan;
        }

        BoundingBox box() {
            try {
                return (BoundingBox) h.boxMethod.invoke(scan);
            } catch (ReflectiveOperationException e) {
                throw unwrap(e);
            }
        }

        boolean advance() {
            try {
                return (Boolean) h.advanceMethod.invoke(scan);
            } catch (ReflectiveOperationException e) {
                throw unwrap(e);
            }
        }

        /**
         * 与 {@code OwnDismantle.commit} 保持一致：执行最终 {@code check()} 并合入 {@code scan.result().foreign}。
         */
        SurveyResult finalSnapshot() {
            try {
                Object checked = h.checkMethod.invoke(scan);
                Object scanned = h.resultMethod.invoke(scan);
                Map<Block, Integer> missing = copyBlockCounts(h.missingField.get(checked));
                Map<Block, Integer> foreign = copyBlockCounts(h.foreignField.get(checked));
                for (var entry : copyBlockCounts(h.foreignField.get(scanned)).entrySet()) {
                    foreign.merge(entry.getKey(), entry.getValue(), Integer::sum);
                }
                Map<Block, int[]> loads = copyLoads(h.loadsField.get(checked));
                boolean yardBusy = h.yardBusyField.getBoolean(checked);
                int yardStored = h.yardStoredField.getInt(checked);
                return new SurveyResult(missing, foreign, loads, yardBusy, yardStored);
            } catch (ReflectiveOperationException e) {
                throw unwrap(e);
            }
        }

        @SuppressWarnings("unchecked")
        private static Map<Block, Integer> copyBlockCounts(Object raw) {
            Map<Block, Integer> source = (Map<Block, Integer>) raw;
            return source == null ? new LinkedHashMap<>() : new LinkedHashMap<>(source);
        }

        @SuppressWarnings("unchecked")
        private static Map<Block, int[]> copyLoads(Object raw) {
            Map<Block, int[]> source = (Map<Block, int[]>) raw;
            Map<Block, int[]> copy = new LinkedHashMap<>();
            if (source != null) {
                for (var entry : source.entrySet()) {
                    int[] arr = entry.getValue();
                    copy.put(entry.getKey(), arr == null ? new int[3] : arr.clone());
                }
            }
            return copy;
        }
    }

    private record Handles(
            Constructor<?> scanCtor,
            Method boxMethod,
            Method advanceMethod,
            Method resultMethod,
            Method checkMethod,
            Field missingField,
            Field foreignField,
            Field loadsField,
            Field yardBusyField,
            Field yardStoredField,
            Method partsMethod,
            Method partNameMethod,
            Method partModuleMethod
    ) {}
}
