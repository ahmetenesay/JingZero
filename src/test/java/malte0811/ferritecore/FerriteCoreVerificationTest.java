package malte0811.ferritecore;

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Table;
import malte0811.ferritecore.classloading.FastImmutableMapDefiner;
import malte0811.ferritecore.ducks.FastMapStateHolder;
import malte0811.ferritecore.fastmap.FastMap;
import malte0811.ferritecore.fastmap.PropertyIndexer;
import malte0811.ferritecore.fastmap.table.CrashNeighborTable;
import malte0811.ferritecore.fastmap.table.FastmapNeighborTable;
import malte0811.ferritecore.impl.Deduplicator;
import malte0811.ferritecore.util.PredicateHelper;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.Property;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Verification Suite for JingZero's malte0811 FerriteCore (MIT) MC 1.20.1 / Forge port
 * under {@code malte0811.ferritecore}.
 */
public final class FerriteCoreVerificationTest {

    private static int passed = 0;
    private static int failed = 0;

    static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println("  JingZero FerriteCore (MIT) malte0811.ferritecore Verification Suite");
        System.out.println("================================================================================");

        runTest("License, Notice & Mixin Config Integrity", FerriteCoreVerificationTest::testLicenseAndNotice);
        runTest("PropertyIndexer Bool/Int/Direction Parity", FerriteCoreVerificationTest::testPropertyIndexers);
        runTest("FastMap Binary & Compact Neighbor Lookups", FerriteCoreVerificationTest::testFastMapModes);
        runTest("FastMapEntryImmutableMap & EntrySet View", FerriteCoreVerificationTest::testFastImmutableMap);
        runTest("FastmapNeighborTable & CrashNeighborTable", FerriteCoreVerificationTest::testNeighborTables);
        runTest("Deduplicator Variant & Predicate Canonicalization", FerriteCoreVerificationTest::testDeduplicatorAndPredicates);

        System.out.println("================================================================================");
        System.out.printf("  FERRITECORE TEST RESULTS: Passed: %d | Failed: %d%n", passed, failed);
        System.out.println("================================================================================");
        if (failed > 0) {
            throw new RuntimeException("FerriteCoreVerificationTest FAILED with " + failed + " failures!");
        }
    }

    private static void runTest(String name, Runnable r) {
        System.out.print("[TEST] " + name + " ... ");
        try {
            r.run();
            passed++;
            System.out.println("PASSED");
        } catch (Throwable t) {
            failed++;
            System.out.println("FAILED: " + t.getMessage());
            t.printStackTrace(System.out);
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }

    private static void testLicenseAndNotice() {
        Path license = Path.of("src", "main", "java", "malte0811", "ferritecore", "LICENSE_FERRITECORE.txt");
        Path notice = Path.of("src", "main", "java", "malte0811", "ferritecore", "NOTICE_FERRITECORE.txt");
        Path mixinJson = Path.of("src", "main", "resources", "ferritecore.mixins.json");
        assertTrue(Files.isRegularFile(license), "LICENSE_FERRITECORE.txt must exist");
        assertTrue(Files.isRegularFile(notice), "NOTICE_FERRITECORE.txt must exist");
        assertTrue(Files.isRegularFile(mixinJson), "ferritecore.mixins.json must exist");
        try {
            String licText = Files.readString(license);
            String notText = Files.readString(notice);
            String jsonText = Files.readString(mixinJson);
            assertTrue(licText.contains("MIT License") && licText.contains("malte0811"),
                    "LICENSE_FERRITECORE.txt must contain MIT License for malte0811");
            assertTrue(notText.contains("malte0811") && notText.contains("MIT License"),
                    "NOTICE_FERRITECORE.txt must attribute malte0811 & MIT License");
            assertTrue(jsonText.contains("\"malte0811.ferritecore.mixin\""),
                    "ferritecore.mixins.json must declare malte0811.ferritecore.mixin package");
        } catch (Exception e) {
            throw new AssertionError("Failed reading FerriteCore license/notice/mixin files", e);
        }
    }

    private static void testPropertyIndexers() {
        BooleanProperty powered = BooleanProperty.create("powered");
        IntegerProperty age = IntegerProperty.create("age", 0, 7);
        DirectionProperty facing = DirectionProperty.create("facing");

        PropertyIndexer<Boolean> boolIdx = PropertyIndexer.makeIndexer(powered);
        assertTrue(boolIdx.toIndex(Boolean.TRUE) == 0 && Boolean.TRUE.equals(boolIdx.byIndex(0)), "Bool true mismatch");
        assertTrue(boolIdx.toIndex(Boolean.FALSE) == 1 && Boolean.FALSE.equals(boolIdx.byIndex(1)), "Bool false mismatch");

        PropertyIndexer<Integer> intIdx = PropertyIndexer.makeIndexer(age);
        for (int i = 0; i <= 7; i++) {
            assertTrue(intIdx.toIndex(i) == i && Objects.equals(intIdx.byIndex(i), i), "Int mismatch at " + i);
        }

        PropertyIndexer<Direction> dirIdx = PropertyIndexer.makeIndexer(facing);
        for (Direction d : facing.getPossibleValues()) {
            int idx = dirIdx.toIndex(d);
            assertTrue(idx >= 0 && Objects.equals(dirIdx.byIndex(idx), d), "Direction mismatch for " + d);
        }
    }

    private static void testFastMapModes() {
        BooleanProperty lit = BooleanProperty.create("lit");
        IntegerProperty level = IntegerProperty.create("level", 0, 3);
        Collection<Property<?>> props = List.of(lit, level);

        for (boolean compact : new boolean[]{false, true}) {
            Map<Map<Property<?>, Comparable<?>>, MockState> states = new LinkedHashMap<>();
            List<MockState> stateList = new ArrayList<>();
            for (boolean b : lit.getPossibleValues()) {
                for (int l : level.getPossibleValues()) {
                    ImmutableMap<Property<?>, Comparable<?>> propMap = ImmutableMap.of(lit, b, level, l);
                    MockState s = new MockState(propMap);
                    states.put(propMap, s);
                    stateList.add(s);
                }
            }
            FastMap<MockState> fm = new FastMap<>(props, states, compact);
            for (MockState s : stateList) {
                s.setStateMap(fm);
                s.setStateIndex(fm.getIndexOf(s.getVanillaPropertyMap()));
            }
            MockState start = stateList.getFirst();
            for (MockState s : stateList) {
                int idx = s.getStateIndex();
                assertTrue(Objects.equals(fm.getValue(idx, lit), s.getVanillaPropertyMap().get(lit)), "lit mismatch");
                assertTrue(Objects.equals(fm.getValue(idx, level), s.getVanillaPropertyMap().get(level)), "level mismatch");
                MockState toggled = fm.with(idx, lit, !Boolean.TRUE.equals(fm.getValue(idx, lit)));
                assertTrue(toggled != null && toggled != s, "with(lit) must resolve neighbor");
                assertTrue(Objects.equals(fm.getValue(toggled.getStateIndex(), level), fm.getValue(idx, level)),
                        "other property must remain invariant");
            }
            assertTrue(fm.with(start.getStateIndex(), level, 99) == null, "out-of-range value must return null");
        }
    }

    private static void testFastImmutableMap() {
        BooleanProperty waterlogged = BooleanProperty.create("waterlogged");
        IntegerProperty delay = IntegerProperty.create("delay", 1, 4);
        Map<Map<Property<?>, Comparable<?>>, MockState> states = new LinkedHashMap<>();
        MockState target = null;
        for (boolean w : waterlogged.getPossibleValues()) {
            for (int d : delay.getPossibleValues()) {
                ImmutableMap<Property<?>, Comparable<?>> propMap = ImmutableMap.of(waterlogged, w, delay, d);
                MockState s = new MockState(propMap);
                states.put(propMap, s);
                if (!w && d == 3) {
                    target = s;
                }
            }
        }
        FastMap<MockState> fm = new FastMap<>(List.of(waterlogged, delay), states, false);
        assertTrue(target != null, "target state must exist");
        target.setStateMap(fm);
        target.setStateIndex(fm.getIndexOf(target.getVanillaPropertyMap()));

        ImmutableMap<Property<?>, Comparable<?>> fastImmutable = FastImmutableMapDefiner.makeMap(target);
        assertTrue(fastImmutable.size() == 2, "ImmutableMap size must be 2");
        assertTrue(Boolean.FALSE.equals(fastImmutable.get(waterlogged)), "waterlogged must be false");
        assertTrue(Integer.valueOf(3).equals(fastImmutable.get(delay)), "delay must be 3");
        assertTrue(fastImmutable.entrySet().equals(target.getVanillaPropertyMap().entrySet()),
                "entrySet must equal Guava ImmutableMap entrySet");
        assertTrue(fastImmutable.keySet().equals(target.getVanillaPropertyMap().keySet()),
                "keySet must match Guava ImmutableMap keySet");
    }

    private static void testNeighborTables() {
        BooleanProperty open = BooleanProperty.create("open");
        MockState sTrue = new MockState(ImmutableMap.of(open, true));
        MockState sFalse = new MockState(ImmutableMap.of(open, false));
        Map<Map<Property<?>, Comparable<?>>, MockState> states = new LinkedHashMap<>();
        states.put(sTrue.getVanillaPropertyMap(), sTrue);
        states.put(sFalse.getVanillaPropertyMap(), sFalse);
        FastMap<MockState> fm = new FastMap<>(List.of(open), states, false);
        sTrue.setStateMap(fm);
        sTrue.setStateIndex(fm.getIndexOf(sTrue.getVanillaPropertyMap()));
        sFalse.setStateMap(fm);
        sFalse.setStateIndex(fm.getIndexOf(sFalse.getVanillaPropertyMap()));

        Table<Property<?>, Comparable<?>, MockState> table = new FastmapNeighborTable<>(sTrue);
        assertTrue(table.contains(open, false) && !table.contains(open, true), "neighbor table contains mismatch");
        assertTrue(table.get(open, false) == sFalse, "neighbor table get mismatch");
        assertTrue(table.containsValue(sFalse), "containsValue must find sFalse");

        boolean crashed = false;
        try {
            CrashNeighborTable.<MockState>getInstance().get(open, false);
        } catch (UnsupportedOperationException expected) {
            crashed = true;
        }
        assertTrue(crashed, "CrashNeighborTable must throw UnsupportedOperationException on direct access");
    }

    private static void testDeduplicatorAndPredicates() {
        String a = Deduplicator.deduplicateVariant("north=true");
        String b = Deduplicator.deduplicateVariant("north=true");
        assertTrue(a == b, "deduplicateVariant must intern identical Strings");

        List<java.util.function.Predicate<String>> p1 = new ArrayList<>(List.of(s -> s.contains("x"), s -> s.contains("y")));
        PredicateHelper.canonize(p1);
        assertTrue(Deduplicator.and(List.of()).equals(Deduplicator.and(List.of())),
                "Deduplicator.and must return cached identical instance");
        assertTrue(Deduplicator.or(List.of()).equals(Deduplicator.or(List.of())),
                "Deduplicator.or must return cached identical instance");
        Deduplicator.clearTransientCaches();
    }

    private static final class MockState implements FastMapStateHolder<MockState> {
        private final ImmutableMap<Property<?>, Comparable<?>> vanillaMap;
        private ImmutableMap<Property<?>, Comparable<?>> currentMap;
        private FastMap<MockState> stateMap;
        private int stateIndex;
        private Table<Property<?>, Comparable<?>, MockState> neighborTable;

        MockState(ImmutableMap<Property<?>, Comparable<?>> vanillaMap) {
            this.vanillaMap = vanillaMap;
            this.currentMap = vanillaMap;
        }

        @Override
        public FastMap<MockState> getStateMap() {
            return stateMap;
        }

        @Override
        public void setStateMap(FastMap<MockState> newValue) {
            this.stateMap = newValue;
        }

        @Override
        public int getStateIndex() {
            return stateIndex;
        }

        @Override
        public void setStateIndex(int newValue) {
            this.stateIndex = newValue;
        }

        @Override
        public ImmutableMap<Property<?>, Comparable<?>> getVanillaPropertyMap() {
            return vanillaMap;
        }

        @Override
        public void replacePropertyMap(ImmutableMap<Property<?>, Comparable<?>> newMap) {
            this.currentMap = newMap;
        }

        @Override
        public Table<Property<?>, Comparable<?>, MockState> getNeighborTable() {
            return neighborTable;
        }

        @Override
        public void setNeighborTable(Table<Property<?>, Comparable<?>, MockState> table) {
            this.neighborTable = table;
        }
    }
}
