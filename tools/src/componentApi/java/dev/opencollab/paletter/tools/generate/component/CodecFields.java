package dev.opencollab.paletter.tools.generate.component;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import dev.opencollab.paletter.tools.generate.component.ApiModel.EnumRef;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Field;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ObjType;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Scalar;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ScalarKind;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Type;
import dev.opencollab.paletter.tools.generate.component.ComponentGenerator.GenerationException;
import dev.opencollab.paletter.tools.model.rule.EnumTable;
import dev.opencollab.paletter.tools.model.rule.Identity;
import dev.opencollab.paletter.tools.model.rule.Rule;
import dev.opencollab.paletter.tools.model.rule.Table;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static dev.opencollab.paletter.tools.generate.component.WireValues.literal;

/**
 * The top level of a codec window ({@code describe}): per field the rule that reads back, as {@code io.field} with the
 * field's getter and its builder's setter, and the field's other rules as the write-only code inside {@code io.derive}
 * (another leaf gives the value back) or {@code io.oneWay} (nothing does: reading reports it). Below the top level, and
 * for a rule no {@code Leaf} inverts, the code is the write-only encoder's ({@link WindowWire}).
 */
final class CodecFields {
    static final ClassName LEAF = ClassName.get(WireSource.PKG, "Leaf");
    static final ClassName HAND_CODECS = ClassName.get(WireSource.PKG, "HandCodecs");

    private CodecFields() {
    }

    static void fields(WindowWire w, ObjType root) {
        for (Field f : root.fields) {
            if (w.skipped(root, f)) {
                continue;
            }
            if (f.type instanceof ApiModel.UnionRef) {
                throw new GenerationException(w.id() + " " + f.path + " takes several forms; name a hand transform for it in HandTransforms");
            }
            field(w, f);
        }
        // Written from the holder last, in field order, as the write-only encoder does
        Set<String> called = new LinkedHashSet<>();
        for (Field f : root.fields) {
            if (f.transform != null && called.add(f.transform)) {
                transform(w, f.transform, f.path);
            }
            CodeBlock holder = w.code(x -> w.holderRules(f));
            if (!holder.isEmpty()) {
                wrap(w, CodeBlock.of("io.oneWay($S, ", f.path), holder);
            }
        }
    }

    /** A hand transform: its codec ({@link HandTransforms#CODECS}), else the write-only transform through {@code io.oneWay}. */
    static void transform(WindowWire w, String transform, String path) {
        if (HandTransforms.CODECS.contains(transform)) {
            w.code().addStatement("$T.$N(io, c, b)", HAND_CODECS, transform);
            return;
        }
        w.code().addStatement("io.oneWay($S, (ctx, out) -> $T.$N(ctx, out, c))", path.isEmpty() ? w.component().name : path,
            WireSource.TRANSFORMS, transform);
    }

    private static void field(WindowWire w, Field f) {
        boolean recoverable = describe(w, f, "c", "b", ApiSource.className(w.component()));
        CodeBlock rest = w.fieldCode(f);
        w.suppressed.clear();
        if (!rest.isEmpty()) {
            wrap(w, recoverable ? CodeBlock.of("io.derive(") : CodeBlock.of("io.oneWay($S, ", f.path), rest);
        }
    }

    /**
     * The {@code io} calls of a field of the record {@code value} (its builder {@code builder}): a scalar through the rule
     * that reads back, an object field by field with a builder of its own ({@code io.mark} and {@code io.object}).
     *
     * @return whether reading gives the field back: a reading rule, or no rule that writes the value
     */
    private static boolean describe(WindowWire w, Field f, String value, String builder, ClassName holder) {
        if (f.type instanceof ApiModel.ObjRef r) {
            ClassName type = ApiSource.className(w.component()).nestedClass(r.type().name);
            String c = w.local("c");
            String b = w.local("b");
            String m = w.local("m");
            w.code().addStatement("$T $N = $N == null ? null : $N.$N()", type, c, value, value, f.java);
            w.code().addStatement("$T $N = $T.builder()", type.nestedClass("Builder"), b, type);
            w.code().addStatement("int $N = io.mark()", m);
            boolean all = true;
            for (Field child : r.wire().fields) {
                if (w.skipped(r.wire(), child) || child.type instanceof ApiModel.UnionRef) {
                    all = false;
                    continue;
                }
                all &= describe(w, child, c, b, type);
            }
            w.code().addStatement("io.object($N, $N::build, $N::$N)", m, b, builder, f.java);
            return all;
        }
        List<Rule> rules = w.rules(f);
        for (Rule rule : rules) {
            Reader reader = rule.writesValue() ? reader(w, f, rule) : null;
            if (reader != null) {
                String owner = w.sharedOwner(reader.path());
                w.code().addStatement("io.$N($S, $L, $N, $T::$N, $N::$N)", owner == null ? "field" : "own", reader.path(), reader.leaf(),
                    value, holder, f.java, builder, f.java);
                w.suppressed.add(rule.toString());
                return true;
            }
        }
        // Nothing reads it back: a value rule no Leaf inverts, or a list, map or vector whose elements the write-only code writes
        return rules.stream().noneMatch(Rule::writesValue) && (f.type instanceof Scalar || f.type instanceof EnumRef);
    }

    /** The leaf a rule reads back from, and its path. */
    private record Reader(String path, CodeBlock leaf) {
    }

    private static Reader reader(WindowWire w, Field f, Rule r) {
        String wire = r.wire == null ? null : w.strip(r.wire);
        if (wire == null || r.element != null || r.mapEntry || wire.contains("{}")) {
            return null;
        }
        // A rule of every element of a list onto a list leaf: the list itself
        if (wire.endsWith("[]") && r instanceof Identity && !wire.substring(0, wire.length() - 2).contains("[]")) {
            CodeBlock list = list(f.type);
            return list == null ? null : new Reader(wire.substring(0, wire.length() - 2), list);
        }
        CodeBlock leaf = r.nbt == null || wire.contains("[]") ? null : leaf(w, f, r, wire);
        return leaf == null ? null : new Reader(wire, leaf);
    }

    private static CodeBlock list(Type t) {
        if (t instanceof ApiModel.Vec3) {
            return CodeBlock.of("$T.VEC3", LEAF);
        }
        if (t instanceof ApiModel.ListOf l && l.element() instanceof Scalar s) {
            return switch (s.kind()) {
                case STRING -> CodeBlock.of("$T.STRINGS", LEAF);
                case INT -> CodeBlock.of("$T.INTS", LEAF);
                case FLOAT -> CodeBlock.of("$T.FLOATS", LEAF);
                case BOOL -> null;
            };
        }
        return null;
    }

    private static void wrap(WindowWire w, CodeBlock call, CodeBlock body) {
        w.code().add("$L(ctx, out) -> {\n$>", call).add(body).add("$<});\n");
    }

    /**
     * The {@code Leaf} of a rule that reads back, or null: an identity onto a leaf of the component's own node, or a value
     * table no two keys of which share a leaf.
     */
    private static CodeBlock leaf(WindowWire w, Field f, Rule r, String wire) {
        String owner = w.sharedOwner(wire);
        if (owner != null && !owner.equals(w.id())) {
            return null;
        }
        Type t = f.type;
        if (r instanceof Identity) {
            return identity(w, t, r.nbt);
        }
        Map<String, String> table = r instanceof EnumTable e ? e.table : r instanceof Table x && f.documentedValues == null ? x.table : null;
        if (table == null || table.containsValue(Rule.NOT_SENT) || new HashSet<>(table.values()).size() != table.size()) {
            return null;
        }
        CodeBlock.Builder entries = CodeBlock.builder();
        boolean first = true;
        for (Map.Entry<String, String> e : new TreeMap<>(table).entrySet()) {
            entries.add(first ? "" : ", ").add("$T.entry($S, $L)", Map.class, e.getKey(), literal(e.getValue() + " (" + r.nbt + ")"));
            first = false;
        }
        CodeBlock map = CodeBlock.of("$T.ofEntries($L)", Map.class, entries.build());
        if (t instanceof EnumRef e && e.type().external == null) {
            ClassName type = enumClass(w, e);
            return CodeBlock.of("$T.<$T>table($T::value, $T::of, $L)", LEAF, type, type, type, map);
        }
        if (t instanceof Scalar s && s.kind() == ScalarKind.BOOL) {
            return CodeBlock.of("$T.<$T>table($T::valueOf, $T::valueOf, $L)", LEAF, Boolean.class, String.class, Boolean.class, map);
        }
        return null;
    }

    private static CodeBlock identity(WindowWire w, Type t, String nbt) {
        List<String> numeric = List.of("byte", "short", "int", "long", "float", "double");
        if (t instanceof EnumRef e && e.type().external == null && nbt.equals("string")) {
            ClassName type = enumClass(w, e);
            return CodeBlock.of("$T.STRING.map($T::value, $T::of)", LEAF, type, type);
        }
        if (t instanceof Scalar s) {
            return switch (s.kind()) {
                case BOOL -> nbt.equals("byte") ? CodeBlock.of("$T.BOOL", LEAF) : null;
                case STRING -> nbt.equals("string") ? CodeBlock.of("$T.STRING", LEAF) : null;
                case INT -> numeric.contains(nbt) ? CodeBlock.of("$T.integer($S)", LEAF, nbt) : null;
                case FLOAT -> numeric.contains(nbt) ? CodeBlock.of("$T.decimal($S)", LEAF, nbt) : null;
            };
        }
        return null;
    }

    private static ClassName enumClass(WindowWire w, EnumRef e) {
        return (ClassName) ApiSource.typeName(w.component(), e, true);
    }
}
