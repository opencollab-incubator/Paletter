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

    ComponentWire(Comp c, boolean exposed, Map<String, String> owners, Map<Integer, String> versions) {
        this.c = c;
        this.exposed = exposed;
        this.owners = owners;
        this.versions = versions;
    }

    /** @return the encoder class of a component */
    static ClassName className(Comp c) {
        return ClassName.get(WireSource.pkg(c.kind), c.className + (c.standalone ? "Wire" : "Codec"));
    }

    /** Whether the class is a codec ({@code describe(Ops ops, C c)}) rather than a write-only encoder (a standalone type). */
    private boolean codec() {
        return !exposed;
    }

    private String ctx() {
        return codec() ? "ops" : "ctx";
    }

    /** @return the encoder class of the component */
    TypeSpec type() {
        Set<String> transformed = transformedLeaves();
        if (codec()) {
            TypeSpec merged = mergedCodec(transformed);
            if (merged != null) {
                return merged;
            }
            WHOLE_WINDOWS.add(c.id);
        }
        // The body of each window; neighbours that encode the same (the shapes differ only in what the encoder ignores,
        // or the component is a hand transform that dispatches itself) are one window
        List<Window> windows = new ArrayList<>();
        List<CodeBlock> bodies = new ArrayList<>();
        for (Window w : c.wireWindows.isEmpty() ? Collections.<Window>singletonList(null) : c.wireWindows) {
            CodeBlock body = body(w, transformed);
            if (!bodies.isEmpty() && bodies.getLast().toString().equals(body.toString())) {
                Window last = windows.removeLast();
                windows.add(new Window(last.since(), w.until(), last.mapping()));
            } else {
                windows.add(w);
                bodies.add(body);
            }
        }
        TypeSpec.Builder type = TypeSpec.classBuilder(className(c)).addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addJavadoc(codec() ? "Describes {@link $T} ({@code $L}) both ways, for each protocol window: the rules of\n"
                + "{@code data/model/mappings.json}, hand codecs and transforms by name. Not API.\n"
                : "Encodes {@link $T} ({@code $L}) for each protocol window: the rules of\n"
                + "{@code data/model/mappings.json}, hand transforms by name. Not API.\n", ApiSource.className(c), c.name)
            .addAnnotation(AnnotationSpec.builder(SuppressWarnings.class).addMember("value", "{$S, $S, $S}", "unused", "deprecation", "removal").build())
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build());
        if (windows.size() <= 1) {
            if (codec()) {
                return type.addMethod(write().addCode(builder()).addCode(bodies.getFirst()).addCode(result()).build()).build();
            }
            return type.addMethod(write().addCode(bodies.getFirst()).build()).build();
        }
        // The windows must cover every protocol: the last is a plain else, so a gap would be a silent hole
        for (int i = 0; i < windows.size(); i++) {
            boolean first = i == 0;
            boolean last = i == windows.size() - 1;
            if (first && windows.get(i).since() != Integer.MIN_VALUE || last && windows.get(i).until() != Integer.MAX_VALUE
                || !last && windows.get(i).until() != windows.get(i + 1).since()) {
                throw new GenerationException(c.id + ": the protocol windows are not contiguous: " + windows);
            }
        }
        if (codec()) {
            // ops.when(until(V26_40), () -> until26_40(ops, c, b)).orWhen(...).otherwise(() -> from26_60(ops, c, b));
            CodeBlock.Builder dispatch = CodeBlock.builder().add(builder());
            for (int i = 0; i < windows.size(); i++) {
                Window w = windows.get(i);
                if (i == 0) {
                    dispatch.add("ops.when($T.until($L), () -> $N(ops, c, b))\n$>$>", CONDITION, bound(w.until()), name(w));
                } else if (i < windows.size() - 1) {
                    dispatch.add(".orWhen($T.until($L), () -> $N(ops, c, b))\n", CONDITION, bound(w.until()), name(w));
                } else {
                    dispatch.add(".otherwise(() -> $N(ops, c, b));\n$<$<", name(w));
                }
            }
            type.addMethod(write().addCode(dispatch.build()).addCode(result()).build());
            for (int i = 0; i < windows.size(); i++) {
                type.addMethod(window(windows.get(i)).addCode(bodies.get(i)).build());
            }
            return type.build();
        }
        CodeBlock.Builder dispatch = CodeBlock.builder();
        dispatch.addStatement("int protocol = $N.protocol()", ctx());
        for (int i = 0; i < windows.size(); i++) {
            Window w = windows.get(i);
            if (i == 0) {
                dispatch.beginControlFlow("if (protocol < $L)", bound(w.until()));
            } else if (i < windows.size() - 1) {
                dispatch.nextControlFlow("else if (protocol < $L)", bound(w.until()));
            } else {
                dispatch.nextControlFlow("else");
            }
            if (codec()) {
                dispatch.addStatement("$N(ops, c, b)", name(w));
            } else {
                dispatch.addStatement("$N(c, ctx, out)", name(w));
            }
        }
        dispatch.endControlFlow();
        if (codec()) {
            dispatch.add(result());
        }
        type.addMethod(write().addCode(dispatch.build()).build());
        for (int i = 0; i < windows.size(); i++) {
            type.addMethod(window(windows.get(i)).addCode(bodies.get(i)).build());
        }
        return type.build();
    }

    /**
     * The body of a window: with experiment overlays that encode otherwise, a branch per toggle the palette enables and the
     * window itself without them. Several enabled together get a branch each combination: the window with what each
     * changes ({@link OverlayMerge}); where two change the same field, constant or form differently the branch throws (the
     * captures have one toggle on at a time, so what they do together is not known). A component BDS takes only with a
     * toggle is left out without it, with a report entry naming it.
     */
    private CodeBlock body(Window w, Set<String> transformed) {
        WindowWire without = new WindowWire(c, w, exposed, transformed, owners);
        CodeBlock base = w != null && w.gatedBy() != null
            // BDS takes it only with a toggle: say which
            ? CodeBlock.builder().addStatement("$N.drop($L, $S)", ctx(), without.name(), "is not sent to clients without the experiment toggle "
                + w.gatedBy() + " (BDS: " + w.status() + ")").build()
            : without.body();
        if (w == null || w.experiments().isEmpty()) {
            return base;
        }
        Map<String, Window> branching = new TreeMap<>();
        Map<String, CodeBlock> bodies = new TreeMap<>();
        for (Map.Entry<String, Window> overlay : w.experiments().entrySet()) {
            CodeBlock body = new WindowWire(c, overlay.getValue(), exposed, transformed, owners).body();
            // Left out with the toggle as without it (BDS says why in other words): nothing to branch on
            if (body.toString().equals(base.toString()) || !overlay.getValue().status().equals("sent") && !w.status().equals("sent")) {
                continue;
            }
            branching.put(overlay.getKey(), overlay.getValue());
            bodies.put(overlay.getKey(), body);
        }
        if (branching.isEmpty()) {
            return base;
        }
        CodeBlock.Builder b = CodeBlock.builder();
        boolean branched = false;
        for (List<String> toggles : combinations(List.copyOf(branching.keySet()))) {
            CodeBlock body;
            if (toggles.size() == 1) {
                body = bodies.get(toggles.getFirst());
            } else {
                Map<String, JsonObject> overlays = new LinkedHashMap<>();
                toggles.forEach(toggle -> overlays.put(toggle, branching.get(toggle).mapping()));
                OverlayMerge.Result merged = OverlayMerge.merge(w.mapping(), overlays);
                body = merged.conflict() != null
                    ? CodeBlock.builder().addStatement("throw new $T($S)", IllegalStateException.class, c.id + ": the experiments "
                        + merged.conflict() + "; what they do together was never captured, enable one of them").build()
                    : new WindowWire(c, new Window(w.since(), w.until(), merged.mapping()), exposed, transformed, owners).body();
            }
            if (codec()) {
                // ops.when(experiment("a").and(experiment("b")), () -> { ... }).orWhen(...).otherwise(() -> { ... });
                CodeBlock.Builder condition = CodeBlock.builder();
                for (int i = 0; i < toggles.size(); i++) {
                    condition.add(i == 0 ? "$T.experiment($S)" : ".and($T.experiment($S))", CONDITION, toggles.get(i));
                }
                b.add(branched ? ".orWhen($L, () -> {\n$>" : "ops.when($L, () -> {\n$>", condition.build()).add(body).add("$<})");
                branched = true;
                continue;
            }
            String condition = String.join(" && ", toggles.stream().map(toggle -> CodeBlock.of("$N.experiment($S)", ctx(), toggle).toString()).toList());
            if (branched) {
                b.nextControlFlow("else if (" + condition + ")");
            } else {
                b.beginControlFlow("if (" + condition + ")");
                branched = true;
            }
            b.add(body);
        }
        if (codec()) {
            return b.add(".otherwise(() -> {\n$>").add(base).add("$<});\n").build();
        }
        return b.nextControlFlow("else").add(base).endControlFlow().build();
    }

    /**
     * The components whose windows differ in nearly every unit: their codec keeps a method per window (see
     * {@link #mergedCodec}). Filled while generating, for the generator's report.
     */
    static final Set<String> WHOLE_WINDOWS = new java.util.TreeSet<>();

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
     * {@code without}), none where every variant has it. A lone {@code ops.field} takes the condition as its last argument;
     * consecutive units of one condition share an {@code ops.when}. Each variant keeps its units' order.
     *
     * @return the class, or null where the variants share less than a quarter of eight or more units (a method per window
     *         reads better)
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
        long shared = merged.stream().filter(m -> m.cover.size() == variants.size()).count();
        if (variants.size() > 1 && shared * 4 < merged.size() && merged.size() >= 8) {
            return null;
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
            } else if (end - k == 1 && merged.get(k).unit.field() != null) {
                body.addStatement("$L, $L)", merged.get(k).unit.field(), condition);
            } else {
                body.add("ops.when($L, () -> {\n$>", condition);
                merged.subList(k, end).forEach(m -> body.add(m.unit.code()));
                body.add("$<});\n");
            }
            k = end;
        }
        return header().addMethod(write().addCode(body.build()).addCode(result()).build()).build();
    }

    /** The variants of a window: without overlays one; else one per combination of the toggles that change it, and the window without them. */
    private List<Variant> variants(int i, Window w, Set<String> transformed) {
        WindowWire without = new WindowWire(c, w, exposed, transformed, owners);
        List<WindowWire.Unit> base;
        if (w != null && w.gatedBy() != null) {
            base = List.of(new WindowWire.Unit(CodeBlock.builder().addStatement("ops.drop($L, $S)", without.name(),
                "is not sent to clients without the experiment toggle " + w.gatedBy() + " (BDS: " + w.status() + ")").build(), null));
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
            WindowWire with = new WindowWire(c, overlay.getValue(), exposed, transformed, owners);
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
                        + ": the experiments " + result.conflict() + "; what they do together was never captured, enable one of them").build(), null));
                } else {
                    WindowWire both = new WindowWire(c, new Window(w.since(), w.until(), result.mapping()), exposed, transformed, owners);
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
        if (codec()) {
            return MethodSpec.methodBuilder("describe").addModifiers(Modifier.PUBLIC, Modifier.STATIC).returns(ApiSource.nullable(component))
                .addJavadoc("Encodes the component ({@code c}) or decodes it ({@code c} null): {@link $T}.\n", IO)
                .addParameter(ApiSource.nonNull(IO), "ops").addParameter(ApiSource.nullable(component), "c");
        }
        MethodSpec.Builder write = MethodSpec.methodBuilder("write").addModifiers(Modifier.PUBLIC, Modifier.STATIC);
        if (exposed) {
            write.addJavadoc("Writes the {@link $T} of a definition, or for null what BDS sends for a definition without one.\n", component)
                .addParameter(ApiSource.nullable(component), "c");
        } else {
            write.addJavadoc("Writes the component into {@code out}.\n").addParameter(ApiSource.nonNull(component), "c");
        }
        return write.addParameter(ApiSource.nonNull(WIRE_CONTEXT), "ctx").addParameter(ApiSource.nonNull(WIRE_NODE), "out");
    }

    private MethodSpec.Builder window(Window w) {
        ClassName component = ApiSource.className(c);
        if (codec()) {
            return MethodSpec.methodBuilder(name(w)).addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                .addParameter(IO, "ops").addParameter(component, "c").addParameter(component.nestedClass("Builder"), "b");
        }
        return MethodSpec.methodBuilder(name(w)).addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addParameter(exposed ? ApiSource.nullable(component) : component, "c").addParameter(WIRE_CONTEXT, "ctx")
            .addParameter(WIRE_NODE, "out");
    }

    /** A bound of the dispatch: the {@code ComponentIndex} constant of its data version, else the protocol. */
    private CodeBlock bound(int protocol) {
        String version = versions.get(protocol);
        return version == null ? CodeBlock.of("$L", protocol) : CodeBlock.of("$T.V$L", COMPONENT_INDEX, version.replace('.', '_'));
    }

    /** The name of a window's encoder by data version: {@code from<since>Until<until>}, each bound left out where it is open. */
    private String name(Window w) {
        String from = w.since() == Integer.MIN_VALUE ? "" : "from" + version(w.since());
        String until = w.until() == Integer.MAX_VALUE ? "" : (from.isEmpty() ? "until" : "Until") + version(w.until());
        return from + until;
    }

    private String version(int protocol) {
        String version = versions.get(protocol);
        return version == null ? String.valueOf(protocol) : version.replace('.', '_');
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
