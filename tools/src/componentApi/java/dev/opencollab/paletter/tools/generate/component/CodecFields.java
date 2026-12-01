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
import dev.opencollab.paletter.tools.model.rule.Affix;
import dev.opencollab.paletter.tools.model.rule.Bitset;
import dev.opencollab.paletter.tools.model.rule.EnumTable;
import dev.opencollab.paletter.tools.model.rule.HashOrderedSet;
import dev.opencollab.paletter.tools.model.rule.Molang;
import dev.opencollab.paletter.tools.model.rule.OrderedSet;
import dev.opencollab.paletter.tools.model.rule.PackedBits;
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
 * The top level of a codec window ({@code describe}): per field the rule that reads back, as {@code ops.field} with the
 * field's getter and its builder's setter, and the field's other rules as the write-only code inside {@code ops.derived}
 * (another leaf gives the value back) or {@code ops.encodeOnly} (nothing does: reading reports it). Below the top level, and
 * for a rule no {@code Codec} inverts, the code is the write-only encoder's ({@link WindowWire}).
 */
final class CodecFields {
    static final ClassName CODEC = ClassName.get(WireSource.PKG, "Codec");
    /** @return the class of a hand codec ({@link HandTransforms#CODECS}) */
    static ClassName handCodecs(String transform) {
        return ClassName.get(WireSource.PKG, HandTransforms.CODECS.get(transform));
    }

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
            w.cut();
        }
        // Written from the holder last, in field order, as the write-only encoder does
        Set<String> called = new LinkedHashSet<>();
        for (Field f : root.fields) {
            if (f.transform != null && called.add(f.transform)) {
                transform(w, f.transform, f.path);
                w.cut();
            }
            CodeBlock holder = w.code(x -> w.holderRules(f));
            if (!holder.isEmpty()) {
                wrap(w, CodeBlock.of("ops.encodeOnly($S, ", f.path), holder);
                w.cut();
            }
        }
    }

    /** A hand transform: its codec ({@link HandTransforms#CODECS}), else the write-only transform through {@code ops.encodeOnly}. */
    static void transform(WindowWire w, String transform, String path) {
        if (HandTransforms.CODECS.containsKey(transform)) {
            w.code().addStatement("$T.$N(ops, c, b)", handCodecs(transform), transform);
            return;
        }
        w.code().addStatement("ops.encodeOnly($S, (ctx, out) -> $T.$N(ctx, out, c))", path.isEmpty() ? w.component().name : path,
            WireSource.TRANSFORMS, transform);
    }

    /**
     * Where a field is described: the ops variable, the record holding the field and its builder, the holder's class, and
     * the wire prefix of the node ({@code ""} for the component, {@code a.list[]} in an element of a list).
     */
    private record Scope(String ops, String value, String builder, ClassName holder, String prefix) {
    }

    private static void field(WindowWire w, Field f) {
        Scope top = new Scope("ops", "c", "b", ApiSource.className(w.component()), "");
        boolean recoverable = describe(w, f, top);
        // the field's ops calls and its write-only rest are two units: a window that differs only in the rest shares the call
        w.cut();
        rest(w, f, top, recoverable);
    }

    /** The field's write-only code that its {@code ops} calls leave: {@code derived} if they decode it, else {@code encodeOnly}. */
    private static void rest(WindowWire w, Field f, Scope s, boolean recoverable) {
        CodeBlock rest = w.fieldCode(f, s.value(), s.prefix());
        w.suppressed.clear();
        if (!rest.isEmpty()) {
            wrap(w, recoverable ? CodeBlock.of("$N.derived(", s.ops()) : CodeBlock.of("$N.encodeOnly($S, ", s.ops(), f.path), rest);
        }
    }

    /**
     * The {@code ops} calls of a field: a scalar through the rule that decodes, an object field by field with a builder of
     * its own ({@code ops.mark} and {@code ops.object}), a list of objects element by element ({@code ops.list}).
     *
     * @return whether decoding gives the field back: a decoding rule, or no rule that writes the value
     */
    private static boolean describe(WindowWire w, Field f, Scope s) {
        if (f.type instanceof ApiModel.ObjRef r) {
            ClassName type = ApiSource.className(w.component()).nestedClass(r.type().name);
            // At the method's own scope an object's locals are named by its path (damageChance, damageChanceBuilder): the
            // same in every window, so the windows' units compare equal and conditioned ones do not clash
            boolean method = s.ops().equals("ops") && s.prefix().isEmpty();
            String base = s.value().equals("c") ? f.java : s.value() + Character.toUpperCase(f.java.charAt(0)) + f.java.substring(1);
            String c = method ? base : w.local("c");
            String b = method ? base + "Builder" : w.local("b");
            String m = method ? base + "Mark" : w.local("m");
            w.code().addStatement("$T $N = $N == null ? null : $N.$N()", type, c, s.value(), s.value(), f.java);
            w.code().addStatement("$T $N = $T.builder()", type.nestedClass("Builder"), b, type);
            w.code().addStatement("int $N = $N.mark()", m, s.ops());
            boolean all = true;
            java.util.Set<String> called = new LinkedHashSet<>();
            for (Field child : r.wire().fields) {
                if (child.transform != null && HandTransforms.CODECS.containsKey(child.transform)) {
                    if (called.add(child.transform)) {
                        w.code().addStatement("$T.$N($N, $N, $N)", handCodecs(child.transform), child.transform, s.ops(), c, b);
                    }
                    continue;
                }
                if (w.skipped(r.wire(), child) || child.type instanceof ApiModel.UnionRef) {
                    all = false;
                    continue;
                }
                all &= describe(w, child, new Scope(s.ops(), c, b, type, s.prefix()));
            }
            w.code().addStatement("$N.object($N, $N::build, $N::$N)", s.ops(), m, b, s.builder(), f.java);
            return all;
        }
        if (f.type instanceof ApiModel.ListOf l && l.element() instanceof ApiModel.ObjRef r) {
            return list(w, f, r, s);
        }
        List<Rule> rules = w.rules(f);
        // An identity decodes what was given as given; the other rules (distinct, ordered, namespaced) may lose some of it
        List<Rule> byPreference = new java.util.ArrayList<>(rules);
        byPreference.sort(java.util.Comparator.comparing(rule -> !(rule instanceof Identity)));
        for (Rule rule : byPreference) {
            if (rule instanceof PackedBits p && f.type instanceof Scalar sc && sc.kind() == ScalarKind.BOOL && rule.wire != null
                && (s.prefix().isEmpty() || w.strip(rule.wire).startsWith(s.prefix() + "."))) {
                String path = WindowWire.relative(w.strip(rule.wire), s.prefix());
                if (!path.contains("[]")) {
                    w.code().addStatement("$N.decoded($S, $T.bit($LL, $L), $N::$N)", s.ops(), path, CODEC, p.mask, p.inverted, s.builder(), f.java);
                    return true;
                }
            }
            Reader reader = rule.writesValue() ? reader(w, f, rule, s.prefix()) : null;
            if (reader != null) {
                String owner = s.prefix().isEmpty() ? w.sharedOwner(reader.path()) : null;
                CodeBlock call = CodeBlock.of("$N.$N($S, $L, $N, $T::$N, $N::$N", s.ops(), owner == null ? "field" : "own", reader.path(),
                    reader.leaf(), s.value(), s.holder(), f.java, s.builder(), f.java);
                w.code().addStatement("$L)", call);
                if (s.value().equals("c")) {
                    w.pendingField = call;
                }
                w.suppressed.add(rule.toString());
                return true;
            }
        }
        // Nothing reads it back: a value rule no Codec inverts, or a map or vector whose leaves the write-only code writes
        return rules.stream().noneMatch(Rule::writesValue) && (f.type instanceof Scalar || f.type instanceof EnumRef);
    }

    /**
     * A list of objects: {@code ops.list(path, c, C::list, b::list, (e, x) -> { ...; return e.build(x, bx::build); })}, each
     * element's fields described against the element's compound; what an element's field cannot decode is that field's
     * {@code encodeOnly} inside the element.
     */
    private static boolean list(WindowWire w, Field f, ApiModel.ObjRef r, Scope s) {
        String list = w.listPath(r.wire(), s.prefix());
        if (list == null || !s.prefix().isEmpty() && !list.startsWith(s.prefix() + ".")) {
            return false;
        }
        ClassName type = ApiSource.className(w.component()).nestedClass(r.type().name);
        String e = w.local("e");
        String x = w.local("x");
        String b = w.local("b");
        String elementPrefix = list + "[]";
        w.code().add("$N.list($S, $N, $T::$N, $N::$N, ($N, $N) -> {\n$>", s.ops(), WindowWire.relative(list, s.prefix()), s.value(), s.holder(),
            f.java, s.builder(), f.java, e, x);
        w.code().addStatement("$T $N = $T.builder()", type.nestedClass("Builder"), b, type);
        for (java.util.Map.Entry<String, String> constant : w.window().constants().entrySet()) {
            String path = w.strip(constant.getKey());
            if (path.startsWith(elementPrefix + ".") && !path.substring(elementPrefix.length() + 1).contains("[]")) {
                w.code().addStatement("$N.constant($S, $L)", e, path.substring(elementPrefix.length() + 1), literal(constant.getValue()));
            }
        }
        Scope element = new Scope(e, x, b, type, elementPrefix);
        for (Field child : r.wire().fields) {
            if (w.skipped(r.wire(), child) || child.type instanceof ApiModel.UnionRef) {
                continue;
            }
            rest(w, child, element, describe(w, child, element));
        }
        // Transforms and holder descriptors of the element, after its fields as the write-only encoder does
        Set<String> called = new LinkedHashSet<>();
        for (Field child : r.wire().fields) {
            if (child.transform != null && called.add(child.transform)) {
                if (HandTransforms.CODECS.containsKey(child.transform)) {
                    w.code().addStatement("$T.$N($N, $N, $N)", handCodecs(child.transform), child.transform, e, x, b);
                } else {
                    w.code().addStatement("$N.encodeOnly($S, (ctx, out) -> $T.$N(ctx, out, $N))", e, child.path, WireSource.TRANSFORMS, child.transform, x);
                }
            }
            CodeBlock holder = w.code(code -> w.holderRules(child, x, elementPrefix));
            if (!holder.isEmpty()) {
                wrap(w, CodeBlock.of("$N.encodeOnly($S, ", e, child.path), holder);
            }
        }
        w.code().addStatement("return $N.build($N, $N::build)", e, x, b);
        w.code().add("$<});\n");
        w.listed.add(f.path);
        // The list's own leaf is the ops.list's: an empty-list rule of the write-only code would replace its elements
        for (Rule rule : w.rules(f)) {
            if (rule.wire != null && w.strip(rule.wire).equals(list)) {
                w.suppressed.add(rule.toString());
            }
        }
        return true;
    }

    /** The leaf a rule reads back from, and its path relative to the node. */
    private record Reader(String path, CodeBlock leaf) {
    }

    private static Reader reader(WindowWire w, Field f, Rule r, String prefix) {
        String wire = r.wire == null ? null : w.strip(r.wire);
        if (wire == null || r.element != null || r.mapEntry || wire.contains("{}") || !prefix.isEmpty() && !wire.startsWith(prefix + ".")) {
            return null;
        }
        wire = WindowWire.relative(wire, prefix);
        // A rule of every element of a list onto a list leaf: the list itself
        if (wire.endsWith("[]") && !wire.substring(0, wire.length() - 2).contains("[]")) {
            CodeBlock list = switch (r) {
                case Identity i -> list(f.type);
                case OrderedSet o -> strings(w, f.type, o.order == null ? CodeBlock.of("$T.orderedSet(null)", CODEC)
                    : CodeBlock.of("$T.orderedSet($T.of($L))", CODEC, List.class, CodeBlock.join(o.order.stream().map(v -> CodeBlock.of("$S", v)).toList(), ", ")));
                case HashOrderedSet h -> strings(w, f.type, CodeBlock.of("$T.HASH_ORDERED", CODEC));
                default -> null;
            };
            return list == null ? null : new Reader(wire.substring(0, wire.length() - 2), list);
        }
        CodeBlock leaf = r.nbt == null || wire.contains("[]") || wire.isEmpty() ? null : leaf(w, f, r, wire);
        return leaf == null ? null : new Reader(wire, leaf);
    }

    /** A codec of a list of strings for a list field of strings or of an enum's values. */
    private static CodeBlock strings(WindowWire w, Type t, CodeBlock codec) {
        if (t instanceof ApiModel.ListOf l && l.element() instanceof Scalar s && s.kind() == ScalarKind.STRING) {
            return codec;
        }
        if (t instanceof ApiModel.ListOf l && l.element() instanceof EnumRef e && e.type().external == null) {
            ClassName type = enumClass(w, e);
            return CodeBlock.of("$L.xmap(l -> l.stream().map($T::of).toList(), l -> l.stream().map($T::value).toList())", codec, type, type);
        }
        return null;
    }

    private static CodeBlock list(Type t) {
        if (t instanceof ApiModel.Vec3) {
            return CodeBlock.of("$T.VEC3", CODEC);
        }
        if (t instanceof ApiModel.ListOf l && l.element() instanceof Scalar s) {
            return switch (s.kind()) {
                case STRING -> CodeBlock.of("$T.STRINGS", CODEC);
                case INT -> CodeBlock.of("$T.INTS", CODEC);
                case FLOAT -> CodeBlock.of("$T.FLOATS", CODEC);
                case BOOL -> null;
            };
        }
        return null;
    }

    private static void wrap(WindowWire w, CodeBlock call, CodeBlock body) {
        w.code().add("$L(ctx, out) -> {\n$>", call).add(body).add("$<});\n");
    }

    /**
     * The {@code Codec} of a rule that reads back, or null: an identity onto a leaf of the component's own node, or a value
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
        if (r instanceof Affix a && r.nbt.equals("string")) {
            CodeBlock affix = CodeBlock.of("$T.affix($S, $S)", CODEC, a.prefix, a.suffix);
            return t instanceof Scalar s && s.kind() == ScalarKind.STRING ? affix
                : t instanceof EnumRef e && e.type().external == null ? CodeBlock.of("$L.xmap($T::of, $T::value)", affix, enumClass(w, e), enumClass(w, e)) : null;
        }
        if (r instanceof Molang && r.nbt.equals("string") && t instanceof Scalar s && s.kind() == ScalarKind.STRING) {
            return CodeBlock.of("$T.MOLANG", CODEC);
        }
        if (r instanceof Bitset bitset) {
            CodeBlock entries = CodeBlock.join(new TreeMap<>(bitset.bits).entrySet().stream()
                .map(e -> CodeBlock.of("$T.entry($S, $LL)", Map.class, e.getKey(), e.getValue())).toList(), ", ");
            return strings(w, t, CodeBlock.of("$T.bits($S, $T.ofEntries($L))", CODEC, r.nbt, Map.class, entries));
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
            return CodeBlock.of("$T.<$T>table($T::value, $T::of, $L)", CODEC, type, type, type, map);
        }
        if (t instanceof Scalar s && s.kind() == ScalarKind.BOOL) {
            return CodeBlock.of("$T.<$T>table($T::valueOf, $T::valueOf, $L)", CODEC, Boolean.class, String.class, Boolean.class, map);
        }
        return null;
    }

    private static CodeBlock identity(WindowWire w, Type t, String nbt) {
        List<String> numeric = List.of("byte", "short", "int", "long", "float", "double");
        if (t instanceof EnumRef e && e.type().external == null && nbt.equals("string")) {
            ClassName type = enumClass(w, e);
            return CodeBlock.of("$T.STRING.xmap($T::of, $T::value)", CODEC, type, type);
        }
        if (t instanceof Scalar s) {
            return switch (s.kind()) {
                case BOOL -> nbt.equals("byte") ? CodeBlock.of("$T.BOOL", CODEC) : null;
                case STRING -> nbt.equals("string") ? CodeBlock.of("$T.STRING", CODEC) : null;
                case INT -> numeric.contains(nbt) ? List.of("byte", "short", "int").contains(nbt) ? CodeBlock.of("$T.$N", CODEC, nbt.toUpperCase(java.util.Locale.ROOT))
                    : CodeBlock.of("$T.intAs($S)", CODEC, nbt) : null;
                case FLOAT -> numeric.contains(nbt) ? nbt.equals("float") ? CodeBlock.of("$T.FLOAT", CODEC) : CodeBlock.of("$T.floatAs($S)", CODEC, nbt) : null;
            };
        }
        return null;
    }

    private static ClassName enumClass(WindowWire w, EnumRef e) {
        return (ClassName) ApiSource.typeName(w.component(), e, true);
    }
}
