package dev.opencollab.paletter.tools.generate.component;

import com.google.gson.JsonObject;
import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Comp;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Field;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ObjType;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Window;
import dev.opencollab.paletter.tools.generate.component.ComponentGenerator.GenerationException;
import dev.opencollab.paletter.tools.model.rule.Constant;
import dev.opencollab.paletter.tools.model.rule.Rule;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static dev.opencollab.paletter.tools.generate.component.WireSource.WIRE_CONTEXT;
import static dev.opencollab.paletter.tools.generate.component.WireSource.WIRE_NODE;

/**
 * The encoder class of one component, {@code <Component>Wire} in the kind's package under {@code internal.component}: a
 * body per protocol window ({@link WindowWire}), neighbours that encode the same joined, and with several windows a
 * {@code write} that dispatches on the protocol and covers every protocol.
 */
final class ComponentWire {
    private static final ClassName COMPONENT_INDEX = ClassName.get(WireSource.PKG, "ComponentIndex");
    static final ClassName IO = ClassName.get(WireSource.PKG, "Ops");
    static final ClassName CONDITION = ClassName.get(WireSource.PKG, "Condition");

    private final Comp c;
    /** Whether the encoder is called from outside (a standalone type of the definition core, e.g. the menu category). */
    private final boolean exposed;
    /** The owner of each leaf several components of the kind write ({@link SharedLeaves}). */
    private final Map<String, String> owners;
    /** The data version of each window protocol: it names the window encoders and the bounds of the dispatch. */
    private final Map<Integer, String> versions;
    /** The tables and value sets of the class, named once ({@link CodecConstants}). */
    private final CodecConstants constants = new CodecConstants();

    ComponentWire(Comp c, boolean exposed, Map<String, String> owners, Map<Integer, String> versions) {
        this.c = c;
        this.exposed = exposed;
        this.owners = owners;
        this.versions = versions;
    }

    /** @return the encoder class of a component */
    static ClassName className(Comp c) {
        return ClassName.get(WireSource.pkg(c.kind), c.className + "Codec");
    }

    /** @return the codec class of the component: one {@code describe} ({@link #mergedCodec}) */
    TypeSpec type() {
        return mergedCodec(transformedLeaves());
    }

    /** One way a window encodes: the window, the experiment combination it holds for (null: every one), its units. */
    private record Variant(int window, List<String> on, List<String> toggles, List<WindowWire.Unit> units) {
    }

    /** A unit of the merged codec and the variants that have it. */
    private static final class Merged {
        final WindowWire.Unit unit;
        final Set<Integer> cover = new TreeSet<>();

        Merged(WindowWire.Unit unit) {
            this.unit = unit;
        }
    }

    /**
     * One {@code describe} for every window and experiment overlay: each unit (a field, a constant, a write-only block) once,
     * under the condition of the variants that have it ({@code since}, {@code until}, {@code between}, {@code experiment},
     * {@code without}), none where every variant has it. Consecutive units of one condition share an
     * {@code ops.when}. Each variant keeps its units' order.
     */
    private TypeSpec mergedCodec(Set<String> transformed) {
        List<Window> windows = c.wireWindows.isEmpty() ? Collections.<Window>singletonList(null) : c.wireWindows;
        for (int i = 0; i < windows.size() - 1; i++) {
            if (windows.get(i).until() != windows.get(i + 1).since()) {
                throw new GenerationException(c.id + ": the protocol windows are not contiguous: " + windows);
            }
        }
        List<Variant> variants = new ArrayList<>();
        for (int i = 0; i < windows.size(); i++) {
            variants.addAll(variants(i, windows.get(i), transformed));
        }
        List<Merged> merged = new ArrayList<>();
        for (int v = 0; v < variants.size(); v++) {
            int pos = -1;
            for (WindowWire.Unit unit : variants.get(v).units()) {
                int found = -1;
                for (int j = pos + 1; j < merged.size(); j++) {
                    if (merged.get(j).unit.code().toString().equals(unit.code().toString())) {
                        found = j;
                        break;
                    }
                }
                if (found < 0) {
                    found = pos + 1;
                    merged.add(found, new Merged(unit));
                }
                merged.get(found).cover.add(v);
                pos = found;
            }
        }
        CodeBlock.Builder body = CodeBlock.builder().add(builder());
        for (int k = 0; k < merged.size(); ) {
            CodeBlock condition = condition(merged.get(k).cover, variants, windows);
            int end = k + 1;
            while (end < merged.size() && String.valueOf(condition(merged.get(end).cover, variants, windows)).equals(String.valueOf(condition))) {
                end++;
            }
            if (condition == null) {
                merged.subList(k, end).forEach(m -> body.add(m.unit.code()));
            } else {
                body.add("ops.when($L, () -> {\n$>", condition);
                merged.subList(k, end).forEach(m -> body.add(m.unit.code()));
                body.add("$<});\n");
            }
            k = end;
        }
        CodeBlock code = body.build();
        return header().addFields(constants.fields(code.toString())).addMethod(write().addCode(code).addCode(result()).build()).build();
    }

    /** The variants of a window: without overlays one; else one per combination of the toggles that change it, and the window without them. */
    private List<Variant> variants(int i, Window w, Set<String> transformed) {
        WindowWire without = new WindowWire(c, w, exposed, transformed, owners, constants);
        List<WindowWire.Unit> base;
        if (w != null && w.gatedBy() != null) {
            base = List.of(new WindowWire.Unit(CodeBlock.builder().addStatement("ops.drop($S)",
                "is not sent to clients without the experiment toggle " + w.gatedBy() + " (BDS: " + w.status() + ")").build()));
        } else {
            without.body();
            base = without.units;
        }
        if (w == null || w.experiments().isEmpty()) {
            return List.of(new Variant(i, null, null, base));
        }
        String baseText = CodeBlock.join(base.stream().map(WindowWire.Unit::code).toList(), "").toString();
        Map<String, Window> branching = new TreeMap<>();
        Map<String, List<WindowWire.Unit>> overlays = new TreeMap<>();
        for (Map.Entry<String, Window> overlay : w.experiments().entrySet()) {
            WindowWire with = new WindowWire(c, overlay.getValue(), exposed, transformed, owners, constants);
            CodeBlock body = with.body();
            if (body.toString().equals(baseText) || !overlay.getValue().status().equals("sent") && !w.status().equals("sent")) {
                continue;
            }
            branching.put(overlay.getKey(), overlay.getValue());
            overlays.put(overlay.getKey(), with.units);
        }
        if (branching.isEmpty()) {
            return List.of(new Variant(i, null, null, base));
        }
        List<String> toggles = List.copyOf(branching.keySet());
        List<Variant> out = new ArrayList<>();
        for (List<String> combination : combinations(toggles)) {
            List<WindowWire.Unit> units;
            if (combination.size() == 1) {
                units = overlays.get(combination.getFirst());
            } else {
                Map<String, JsonObject> mappings = new LinkedHashMap<>();
                combination.forEach(toggle -> mappings.put(toggle, branching.get(toggle).mapping()));
                OverlayMerge.Result result = OverlayMerge.merge(w.mapping(), mappings);
                if (result.conflict() != null) {
                    units = List.of(new WindowWire.Unit(CodeBlock.builder().addStatement("throw new $T($S)", IllegalStateException.class, c.id
                        + ": the experiments " + result.conflict() + "; what they do together was never captured, enable one of them").build()));
                } else {
                    WindowWire both = new WindowWire(c, new Window(w.since(), w.until(), result.mapping()), exposed, transformed, owners, constants);
                    both.body();
                    units = both.units;
                }
            }
            out.add(new Variant(i, combination, toggles, units));
        }
        out.add(new Variant(i, List.of(), toggles, base));
        return out;
    }

    /**
     * The shortest condition over the toggles that holds for exactly the combinations given (each the set of toggles on): the
     * fewest conjunctions of {@code experiment} and {@code without}, the widest first ({@code experiment("b")} for b on with
     * a on and with a off).
     */
    static CodeBlock combos(List<List<String>> combinations, List<String> toggles) {
        int n = toggles.size();
        java.util.Set<Integer> wanted = new TreeSet<>();
        for (List<String> on : combinations) {
            int mask = 0;
            for (int t = 0; t < n; t++) {
                mask |= on.contains(toggles.get(t)) ? 1 << t : 0;
            }
            wanted.add(mask);
        }
        // Each pattern: per toggle on (1), off (2) or either (0); a pattern is usable if all it covers is wanted
        List<int[]> patterns = new ArrayList<>();
        int count = (int) Math.pow(3, n);
        for (int p = 0; p < count; p++) {
            int[] pattern = new int[n];
            for (int t = 0, x = p; t < n; t++, x /= 3) {
                pattern[t] = x % 3;
            }
            if (covered(pattern).stream().allMatch(wanted::contains)) {
                patterns.add(pattern);
            }
        }
        patterns.sort(Comparator.comparingInt(p -> (int) java.util.Arrays.stream(p).filter(v -> v != 0).count()));
        java.util.Set<Integer> left = new TreeSet<>(wanted);
        List<CodeBlock> terms = new ArrayList<>();
        while (!left.isEmpty()) {
            int[] best = patterns.stream().max(Comparator.comparingLong(p -> covered(p).stream().filter(left::contains).count())).orElseThrow();
            left.removeAll(covered(best));
            List<CodeBlock> literals = new ArrayList<>();
            for (int t = 0; t < n; t++) {
                if (best[t] != 0) {
                    literals.add(CodeBlock.of(best[t] == 1 ? "$T.experiment($S)" : "$T.without($S)", CONDITION, toggles.get(t)));
                }
            }
            terms.add(and(literals));
        }
        return or(terms);
    }

    /** The combinations (bit masks of toggles on) a pattern covers. */
    private static List<Integer> covered(int[] pattern) {
        List<Integer> masks = new ArrayList<>(List.of(0));
        for (int t = 0; t < pattern.length; t++) {
            List<Integer> next = new ArrayList<>();
            for (int m : masks) {
                if (pattern[t] != 2) {
                    next.add(m | 1 << t);
                }
                if (pattern[t] != 1) {
                    next.add(m);
                }
            }
            masks = next;
        }
        return masks;
    }

    private static CodeBlock and(List<CodeBlock> terms) {
        CodeBlock.Builder b = CodeBlock.builder().add(terms.getFirst());
        terms.subList(1, terms.size()).forEach(t -> b.add(".and($L)", t));
        return b.build();
    }

    private static CodeBlock or(List<CodeBlock> terms) {
        CodeBlock.Builder b = CodeBlock.builder().add(terms.getFirst());
        terms.subList(1, terms.size()).forEach(t -> b.add(".or($L)", t));
        return b.build();
    }

    /**
     * When a unit holds: null for every variant; else the protocol ranges of the windows it has in every variant, or'd with,
     * per window it has in some variants only, that window's range and those variants' experiment combinations.
     */
    private CodeBlock condition(Set<Integer> cover, List<Variant> variants, List<Window> windows) {
        if (cover.size() == variants.size()) {
            return null;
        }
        boolean[] full = new boolean[windows.size()];
        List<Integer> partial = new ArrayList<>();
        for (int i = 0; i < windows.size(); i++) {
            int window = i;
            List<Integer> of = new ArrayList<>();
            for (int v = 0; v < variants.size(); v++) {
                if (variants.get(v).window() == window) {
                    of.add(v);
                }
            }
            long covered = of.stream().filter(cover::contains).count();
            full[i] = covered == of.size();
            if (covered > 0 && !full[i]) {
                partial.add(i);
            }
        }
        List<CodeBlock> parts = new ArrayList<>();
        for (int i = 0; i < windows.size(); i++) {
            if (full[i] && (i == 0 || !full[i - 1])) {
                int last = i;
                while (last + 1 < windows.size() && full[last + 1]) {
                    last++;
                }
                parts.add(range(windows.get(i).since(), windows.get(last).until()));
            }
        }
        long fullCount = java.util.stream.IntStream.range(0, full.length).filter(i -> full[i]).count();
        for (int i : partial) {
            List<List<String>> on = new ArrayList<>();
            List<String> toggles = null;
            for (int v : cover) {
                if (variants.get(v).window() == i) {
                    on.add(variants.get(v).on());
                    toggles = variants.get(v).toggles();
                }
            }
            CodeBlock combo = combos(on, toggles);
            CodeBlock range = range(windows.get(i).since(), windows.get(i).until());
            // where every other window holds in full, the window's own range adds nothing
            boolean alone = fullCount + partial.size() == windows.size() && partial.size() == 1;
            parts.add(range == null || alone ? combo : CodeBlock.of("$L.and($L)", range, combo));
        }
        return or(parts);
    }

    /** {@code since(A)}, {@code until(B)} or {@code between(A, B)}; null for every protocol. */
    private CodeBlock range(int since, int until) {
        if (since == Integer.MIN_VALUE && until == Integer.MAX_VALUE) {
            return null;
        }
        if (since == Integer.MIN_VALUE) {
            return CodeBlock.of("$T.until($L)", CONDITION, bound(until));
        }
        if (until == Integer.MAX_VALUE) {
            return CodeBlock.of("$T.since($L)", CONDITION, bound(since));
        }
        return CodeBlock.of("$T.between($L, $L)", CONDITION, bound(since), bound(until));
    }

    /** Every non-empty combination of the toggles, the largest first (each of one size in toggle order): the first that holds is taken. */
    static List<List<String>> combinations(List<String> toggles) {
        if (toggles.size() > 8) {
            throw new GenerationException(String.join(", ", toggles) + ": more than 8 experiment overlays in one window");
        }
        List<List<String>> all = new ArrayList<>();
        for (int mask = 1; mask < 1 << toggles.size(); mask++) {
            List<String> combination = new ArrayList<>();
            for (int i = 0; i < toggles.size(); i++) {
                if ((mask & 1 << i) != 0) {
                    combination.add(toggles.get(i));
                }
            }
            all.add(combination);
        }
        all.sort(Comparator.<List<String>>comparingInt(List::size).reversed().thenComparing(Object::toString));
        return all;
    }

    /** The class with its Javadoc, annotation and private constructor. */
    private TypeSpec.Builder header() {
        return TypeSpec.classBuilder(className(c)).addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addJavadoc("Describes {@link $T} ({@code $L}) both ways: the rules of {@code data/model/mappings.json}, each\n"
                + "under the versions and experiments it holds for, hand codecs and transforms by name. Not API.\n", ApiSource.className(c), c.name)
            .addAnnotation(AnnotationSpec.builder(SuppressWarnings.class).addMember("value", "{$S, $S, $S}", "unused", "deprecation", "removal").build())
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build());
    }

    /** The builder a codec reads into: {@code b}, set through the field's setters. */
    private CodeBlock builder() {
        ClassName component = ApiSource.className(c);
        return CodeBlock.builder().addStatement("$T b = $T.builder()", component.nestedClass("Builder"), component).build();
    }

    private CodeBlock result() {
        return CodeBlock.builder().addStatement("return ops.build(c, b::build)").build();
    }

    private MethodSpec.Builder write() {
        TypeName component = ApiSource.className(c);
        return MethodSpec.methodBuilder("describe").addModifiers(Modifier.PUBLIC, Modifier.STATIC).returns(ApiSource.nullable(component))
            .addJavadoc("Encodes the component ({@code c}) or decodes it ({@code c} null): {@link $T}.\n", IO)
            .addParameter(ApiSource.nonNull(IO), "ops").addParameter(ApiSource.nullable(component), "c");
    }

    /** A bound of the dispatch: the {@code ComponentIndex} constant of its data version, else the protocol. */
    private CodeBlock bound(int protocol) {
        String version = versions.get(protocol);
        return version == null ? CodeBlock.of("$L", protocol) : CodeBlock.of("$T.V$L", COMPONENT_INDEX, version.replace('.', '_'));
    }

    /**
     * The leaves the value of a transformed field (or of a field inside it) moves in any window of the component. Its
     * transform writes them in every window (it checks the protocol itself), so a window where such a leaf never varied
     * does not write it as a constant first: the windows would differ only in a value the transform overwrites.
     */
    private Set<String> transformedLeaves() {
        Set<String> leaves = new TreeSet<>();
        for (Window w : c.wireWindows) {
            List<Window> all = new ArrayList<>(List.of(w));
            all.addAll(w.experiments().values());
            for (Window each : all) {
                if (each.sent()) {
                    transformedLeaves(c.root, each, false, leaves);
                }
            }
        }
        return leaves;
    }

    private void transformedLeaves(ObjType o, Window w, boolean inside, Set<String> leaves) {
        for (Field f : o.fields) {
            boolean transformed = inside || f.transform != null || WireRules.writesHolder(w, f);
            if (transformed) {
                for (Rule rule : Rule.all(WireRules.mappingOf(w, f))) {
                    // not what only the field's presence switches: such a constant can be another field's leaf
                    if (!(rule instanceof Constant) || rule.mapEntry) {
                        leaves.add(WindowWire.strip(c, rule.wire));
                    }
                }
            }
            ObjType child = WireRules.objectOf(f.type);
            if (child != null) {
                transformedLeaves(child, w, transformed, leaves);
            }
        }
    }
}
