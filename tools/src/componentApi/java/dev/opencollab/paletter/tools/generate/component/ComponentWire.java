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
