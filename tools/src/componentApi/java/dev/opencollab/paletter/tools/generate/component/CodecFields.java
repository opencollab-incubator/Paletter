package dev.opencollab.paletter.tools.generate.component;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeName;
import dev.opencollab.paletter.tools.generate.component.ApiModel.EnumRef;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Field;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ListOf;
import dev.opencollab.paletter.tools.generate.component.ApiModel.MapOf;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ObjRef;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ObjType;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Scalar;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ScalarKind;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Type;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Vec3;
import dev.opencollab.paletter.tools.generate.component.ComponentGenerator.GenerationException;
import dev.opencollab.paletter.tools.model.rule.Affix;
import dev.opencollab.paletter.tools.model.rule.Bitset;
import dev.opencollab.paletter.tools.model.rule.Constant;
import dev.opencollab.paletter.tools.model.rule.Count;
import dev.opencollab.paletter.tools.model.rule.Descriptor;
import dev.opencollab.paletter.tools.model.rule.EmptyMap;
import dev.opencollab.paletter.tools.model.rule.EnumTable;
import dev.opencollab.paletter.tools.model.rule.HashOrderedSet;
import dev.opencollab.paletter.tools.model.rule.Identity;
import dev.opencollab.paletter.tools.model.rule.Linear;
import dev.opencollab.paletter.tools.model.rule.Molang;
import dev.opencollab.paletter.tools.model.rule.OrderedSet;
import dev.opencollab.paletter.tools.model.rule.PackedBits;
import dev.opencollab.paletter.tools.model.rule.Rule;
import dev.opencollab.paletter.tools.model.rule.Table;

import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static dev.opencollab.paletter.tools.generate.component.WireValues.literal;

/**
 * The fields of a codec window ({@code describe}), from the rules of {@code mappings.json}:
 * <ul>
 *   <li>the rule a field decodes from as {@code ops.field} with the field's getter and its builder's setter (an object field
 *   by field with a builder of its own, a list of objects element by element);</li>
 *   <li>its other rules as {@code ops.encoded} with their codec (a fan-out table, a second leaf, a number function, a
 *   constant its presence switches on);</li>
 *   <li>what BDS sends for it unset as {@code ops.absent}, a value the window cannot send as a guarded {@code ops.drop}, a
 *   value no table has a leaf for as {@code ops.unknown}, and a field nothing decodes as {@code ops.notDecoded}.</li>
 * </ul>
 * A rule no codec describes fails the generation: name a hand codec for it ({@link HandTransforms}).
 */
final class CodecFields {
    static final ClassName CODEC = ClassName.get(WireSource.PKG, "Codec");
    private static final ClassName SHARE = ComponentWire.IO.nestedClass("Share");

    /** @return the class of a hand codec ({@link HandTransforms#CODECS}) */
    static ClassName handCodecs(String transform) {
        return ClassName.get(WireSource.PKG, HandTransforms.CODECS.get(transform));
    }

    private CodecFields() {
    }

    /**
     * Where a field is described: the ops variable, the record holding the field and its builder, the holder's class, and
     * the wire prefix of the node ({@code ""} for the component, {@code a.list[]} in an element of a list).
     */
    private record Scope(String ops, String value, String builder, ClassName holder, String prefix) {
        /** Whether this is the describe method's own scope: each statement may be a unit of its own. */
        boolean top() {
            return ops.equals("ops") && value.equals("c");
        }
    }

    static void fields(WindowWire w, ObjType root) {
        Scope top = new Scope("ops", "c", "b", ApiSource.className(w.component()), "");
        for (Field f : root.fields) {
            if (w.skipped(root, f)) {
                continue;
            }
            if (f.type instanceof ApiModel.UnionRef) {
                throw new GenerationException(w.id() + " " + f.path + " takes several forms; name a hand transform for it in HandTransforms");
            }
            boolean recoverable = describe(w, f, top);
            // an object's locals are the object unit's: its other statements stay in that unit
            if (!(f.type instanceof ObjRef)) {
                w.cut();
            }
            for (CodeBlock statement : rest(w, f, top, recoverable)) {
                w.code().add(statement);
                if (!(f.type instanceof ObjRef)) {
                    w.cut();
                }
            }
            w.cut();
        }
        holders(w, root, top);
    }

    /** The transforms and holder descriptors of an object's fields, after its generic fields as BDS's own order has them. */
    private static void holders(WindowWire w, ObjType o, Scope s) {
        Set<String> called = new LinkedHashSet<>();
        for (Field f : o.fields) {
            if (f.transform != null && called.add(f.transform)) {
                transform(w, f.transform, f.path, s);
                if (s.top()) {
                    w.cut();
                }
            }
            for (CodeBlock statement : descriptors(w, f, s)) {
                w.code().add(statement);
                if (s.top()) {
                    w.cut();
                }
            }
        }
    }

    /** A hand transform: its codec ({@link HandTransforms#CODECS}), else the write-only transform through {@code ops.encodeOnly}. */
    static void transform(WindowWire w, String transform, String path, Scope s) {
        if (HandTransforms.CODECS.containsKey(transform)) {
            w.code().addStatement("$T.$N($N, $N, $N)", handCodecs(transform), transform, s.ops(), s.value(), s.builder());
            return;
        }
        w.code().addStatement("$N.encodeOnly($S, (ctx, out) -> { if ($N != null) $T.$N(ctx, out, $N); })", s.ops(),
            path.isEmpty() ? w.component().name : path, s.value(), WireSource.TRANSFORMS, transform, s.value());
    }

    /** A component-level transform. */
    static void transform(WindowWire w, String transform) {
        transform(w, transform, "", new Scope("ops", "c", "b", ApiSource.className(w.component()), ""));
    }

    /**
     * A block descriptor written from the record that holds the field ({@code descriptor} rules of blocks): its {@code name},
     * {@code states} (as ints, {@code Codec.BLOCK_STATES}) and {@code tags}, "" for what is not set. Encode only.
     */
    private static List<CodeBlock> descriptors(WindowWire w, Field f, Scope s) {
        List<CodeBlock> out = new ArrayList<>();
        for (Rule r : w.rules(f)) {
            if (r instanceof Descriptor d && d.writesHolder()) {
                String path = WindowWire.relative(w.strip(r.wire), s.prefix());
                String prefix = path.isEmpty() ? "" : path + ".";
                out.add(statement("$N.encoded($S, $T.STRING, $N, x -> $T.requireNonNullElse(x.name(), \"\"))", s.ops(), prefix + "name", CODEC,
                    s.value(), Objects.class));
                out.add(statement("$N.encoded($S, $T.BLOCK_STATES, $N, x -> x.states())", s.ops(), prefix + "states", CODEC, s.value()));
                out.add(statement("$N.encoded($S, $T.STRING, $N, x -> $T.requireNonNullElse(x.tags(), \"\"))", s.ops(), prefix + "tags", CODEC,
                    s.value(), Objects.class));
                out.add(statement("$N.notDecoded($S)", s.ops(), f.path));
            }
        }
        return out;
    }

    /**
     * The {@code ops} calls of a field that decode it: a value through the rule that decodes, an object field by field with
     * a builder of its own ({@code ops.mark} and {@code ops.object}), a list of objects element by element ({@code ops.list}).
     *
     * @return whether decoding gives the field back: a decoding rule, or no rule that writes the value
     */
    private static boolean describe(WindowWire w, Field f, Scope s) {
        if (f.type instanceof ObjRef r) {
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
            Scope inner = new Scope(s.ops(), c, b, type, s.prefix());
            boolean all = true;
            for (Field child : r.wire().fields) {
                if (w.skipped(r.wire(), child)) {
                    all &= child.transform != null && HandTransforms.CODECS.containsKey(child.transform);
                    continue;
                }
                if (child.type instanceof ApiModel.UnionRef) {
                    throw new GenerationException(w.id() + " " + child.path + " takes several forms; name a hand transform for it in HandTransforms");
                }
                boolean recoverable = describe(w, child, inner);
                all &= recoverable;
                rest(w, child, inner, recoverable).forEach(w.code()::add);
            }
            holders(w, r.wire(), inner);
            w.code().addStatement("$N.object($N, $N::build, $N::$N)", s.ops(), m, b, s.builder(), f.java);
            return all;
        }
        if (f.type instanceof ListOf l && l.element() instanceof ObjRef r) {
            return list(w, f, r, s);
        }
        List<Rule> rules = w.rules(f);
        // An identity decodes what was given as given; the other rules (distinct, ordered, namespaced) may lose some of it
        List<Rule> byPreference = new ArrayList<>(rules);
        byPreference.sort(Comparator.comparing(rule -> !(rule instanceof Identity)));
        for (Rule rule : byPreference) {
            Reader reader = rule.writesValue() || rule instanceof PackedBits ? reader(w, f, rule, s.prefix()) : null;
            if (reader != null) {
                String owner = s.prefix().isEmpty() ? w.sharedOwner(reader.path()) : null;
                CodeBlock call = CodeBlock.of("$N.$N($S, $L, $N, $T::$N, $N::$N", s.ops(), owner == null ? "field" : "own", reader.path(),
                    reader.codec(), s.value(), s.holder(), f.java, s.builder(), f.java);
                w.code().addStatement("$L)", call);
                if (s.value().equals("c")) {
                    w.pendingField = call;
                }
                w.suppressed.add(rule.toString());
                return true;
            }
        }
        // Nothing decodes it: a value rule no codec inverts, or a map or vector whose leaves are encoded per entry or axis
        return rules.stream().noneMatch(Rule::writesValue) && (f.type instanceof Scalar || f.type instanceof EnumRef);
    }

    /**
     * A list of objects: {@code ops.list(path, c, C::list, b::list, (e, x) -> { ...; return e.build(x, bx::build); })}, each
     * element's fields described against the element's compound.
     */
    private static boolean list(WindowWire w, Field f, ObjRef r, Scope s) {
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
        for (Map.Entry<String, String> constant : w.window().constants().entrySet()) {
            String path = w.strip(constant.getKey());
            if (path.startsWith(elementPrefix + ".") && !path.substring(elementPrefix.length() + 1).contains("[]")) {
                w.code().addStatement("$N.constant($S, $L)", e, path.substring(elementPrefix.length() + 1), literal(constant.getValue()));
            }
        }
        Scope element = new Scope(e, x, b, type, elementPrefix);
        for (Field child : r.wire().fields) {
            if (w.skipped(r.wire(), child)) {
                continue;
            }
            if (child.type instanceof ApiModel.UnionRef) {
                throw new GenerationException(w.id() + " " + child.path + " takes several forms; name a hand transform for it in HandTransforms");
            }
            boolean recoverable = describe(w, child, element);
            rest(w, child, element, recoverable).forEach(w.code()::add);
        }
        holders(w, r.wire(), element);
        w.code().addStatement("return $N.build($N, $N::build)", e, x, b);
        w.code().add("$<});\n");
        w.listed.add(f.path);
        // The list's own leaf is the ops.list's
        for (Rule rule : w.rules(f)) {
            if (rule.wire != null && w.strip(rule.wire).equals(list)) {
                w.suppressed.add(rule.toString());
            }
        }
        return true;
    }

    /**
     * The statements of a field besides those that decode it ({@link #describe}): its other rules, its leaves when unset or
     * null ({@code nullAs}), the report of a value the window cannot send or a table has no leaf for.
     */
    private static List<CodeBlock> rest(WindowWire w, Field f, Scope s, boolean recoverable) {
        List<CodeBlock> out = new ArrayList<>();
        CodeBlock get = CodeBlock.of("$T::$N", s.holder(), f.java);
        boolean values = false;
        if (!(f.type instanceof ObjRef) && !(f.type instanceof ListOf l && l.element() instanceof ObjRef && w.listed.contains(f.path))) {
            for (Rule r : w.rules(f)) {
                if (w.suppressed.contains(r.toString()) || r instanceof Descriptor d && d.writesHolder()) {
                    continue;
                }
                String wire = r.wire == null ? null : w.strip(r.wire);
                if (r instanceof Constant constant) {
                    if (wire == null || !w.presenceConstant(f, wire, s.prefix()) || r.nbt == null && !constant.value.equals(Rule.NOT_SENT)) {
                        continue;
                    }
                    CodeBlock nbt = constant.value.equals(Rule.NOT_SENT) ? CodeBlock.of("$T.REMOVE", CODEC) : literal(constant.value + " (" + r.nbt + ")");
                    out.add(encoded(w, s, WindowWire.relative(wire, s.prefix()), CodeBlock.of("$T.constant($L)", CODEC, nbt), get));
                    continue;
                }
                if (!r.writesValue() && !(r instanceof PackedBits)) {
                    continue;
                }
                Leaf leaf = leaf(w, f, r, s);
                if (leaf == null) {
                    throw new GenerationException(w.id() + " " + f.path + ": no codec for the " + r.kind() + " rule onto " + r.wire
                        + "; name a hand codec for it in HandTransforms");
                }
                out.add(encoded(w, s, leaf.path(), leaf.codec(), leaf.get() == null ? get : leaf.get()));
                values = true;
            }
            out.addAll(unknowns(w, f, s));
        }
        if (ApiSource.nullable(f) && f.nullAs != null) {
            // for null, what the documented value null stands for writes
            for (Rule r : w.rules(f)) {
                if (!r.writesValue()) {
                    continue;
                }
                String value = r.evaluate(new JsonPrimitive(f.nullAs));
                if (value == null) {
                    throw new GenerationException(w.id() + " " + f.path + ": the " + r.kind() + " rule writes nothing for " + f.nullAs);
                }
                String wire = w.strip(r.wire);
                if (WindowWire.placeable(wire, s.prefix())) {
                    out.add(statement("$N.absent($S, $L, $N, $L)", s.ops(), WindowWire.relative(wire, s.prefix()), literal(value), s.value(), get));
                }
            }
        } else if (ApiSource.nullable(f)) {
            for (Map.Entry<String, CodeBlock> absent : w.absentLeaves(f, s.prefix()).entrySet()) {
                out.add(statement("$N.absent($S, $L, $N, $L)", s.ops(), absent.getKey(), absent.getValue() == null ? "null" : absent.getValue(),
                    s.value(), get));
            }
        }
        CodeBlock unmapped = w.unmappedWhen(f);
        if (unmapped != null) {
            out.add(statement("$N.drop($L, $S, $N, $L)", s.ops(), w.name(), w.unmappedMessage(f), s.value(), unmapped));
        }
        if (values && !recoverable) {
            out.add(statement("$N.notDecoded($S)", s.ops(), f.path));
        }
        return out;
    }

    private static CodeBlock encoded(WindowWire w, Scope s, String path, CodeBlock codec, CodeBlock get) {
        String owner = s.prefix().isEmpty() ? w.sharedOwner(path) : null;
        if (owner == null) {
            return statement("$N.encoded($S, $L, $N, $L)", s.ops(), path, codec, s.value(), get);
        }
        return statement("$N.encoded($T.$N, $S, $L, $N, $L)", s.ops(), SHARE, owner.equals(w.id()) ? "OWN" : "UNOWNED", path, codec, s.value(), get);
    }

    static CodeBlock statement(String format, Object... args) {
        return CodeBlock.builder().addStatement(format, args).build();
    }

    /**
     * The reports of values the field's tables have no leaf for: one per set of known values, sent as the leaves of the
     * field's other rules ({@code changed}) or not at all ({@code drop}).
     */
    private static List<CodeBlock> unknowns(WindowWire w, Field f, Scope s) {
        List<Rule> all = w.rules(f).stream().filter(Rule::writesValue).filter(r -> r.element == null).toList();
        List<String> sent = all.stream().filter(r -> r.knownValues(f.documentedValues) == null).map(r -> w.strip(r.wire)).distinct().toList();
        Map<Set<String>, List<String>> groups = new LinkedHashMap<>();
        for (Rule r : all) {
            Set<String> known = r.knownValues(f.documentedValues);
            if (known != null) {
                groups.computeIfAbsent(known, k -> new ArrayList<>()).add(w.strip(r.wire));
            }
        }
        if (groups.isEmpty()) {
            return List.of();
        }
        Type t = f.type instanceof ListOf l ? l.element() : f.type;
        CodeBlock each = t instanceof EnumRef e ? CodeBlock.of("v.$N()", e.type().accessor) : CodeBlock.of("$T.valueOf(v)", String.class);
        boolean nullable = ApiSource.nullable(f);
        CodeBlock key = f.type instanceof ListOf
            ? nullable ? CodeBlock.of("x -> x.$N() == null ? null : x.$N().stream().map(v -> $L).toList()", f.java, f.java, each)
                : CodeBlock.of("x -> x.$N().stream().map(v -> $L).toList()", f.java, each)
            : t instanceof EnumRef e ? nullable ? CodeBlock.of("x -> x.$N() == null ? null : x.$N().$N()", f.java, f.java, e.type().accessor)
                : CodeBlock.of("x -> x.$N().$N()", f.java, e.type().accessor)
            : CodeBlock.of("x -> x.$N()", f.java);
        List<CodeBlock> out = new ArrayList<>();
        groups.forEach((known, leaves) -> {
            List<String> derived = leaves.stream().distinct().toList();
            String tail = sent.isEmpty() ? " has no known wire value"
                : " is sent as " + String.join(", ", sent) + ", but " + String.join(", ", derived) + (derived.size() == 1 ? " has" : " have")
                + " no known wire value for it and keep" + (derived.size() == 1 ? "s its" : " their") + " default";
            CodeBlock values = CodeBlock.join(known.stream().map(v -> CodeBlock.of("$S", v)).toList(), ", ");
            out.add(statement("$N.unknown($L, $N, $L, $T.of($L), $L, $S, $S)", s.ops(), w.name(), s.value(), key, Set.class, values,
                sent.isEmpty(), f.path, tail));
        });
        return out;
    }

    /** Where a rule writes, relative to the node, its codec, and the getter of what it encodes (null: the field's own). */
    private record Leaf(String path, CodeBlock codec, CodeBlock get) {
    }

    /** The leaf a rule encodes, its codec and the getter of its value: a whole list, an axis or element, a map's entries, a scalar. */
    private static Leaf leaf(WindowWire w, Field f, Rule r, Scope s) {
        String wire = r.wire == null ? null : w.strip(r.wire);
        if (wire == null || !s.prefix().isEmpty() && !wire.startsWith(s.prefix() + ".")) {
            return null;
        }
        String rel = WindowWire.relative(wire, s.prefix());
        Type t = f.type;
        // a rule of every element of a list onto a list leaf: the list itself
        if (rel.endsWith("[]") && !rel.substring(0, rel.length() - 2).contains("[]") && (r.element == null || r.wholeList())) {
            CodeBlock codec = wholeList(w, t, r);
            return codec == null ? null : new Leaf(rel.substring(0, rel.length() - 2), codec, null);
        }
        // a list of scalars sent as compounds holding each value under one key ([{name}])
        int at = rel.lastIndexOf("[].");
        if (at > 0 && r instanceof Identity && t instanceof ListOf l && !(l.element() instanceof ObjRef)
            && !rel.substring(0, at).contains("[]") && !rel.substring(at + 3).contains(".")) {
            CodeBlock codec = strings(w, t, CodeBlock.of("$T.keyed($S)", CODEC, rel.substring(at + 3)));
            return codec == null ? null : new Leaf(rel.substring(0, at), codec, null);
        }
        // a map whose keys reach the wire: a compound of its entries
        if (rel.endsWith("{}") && t instanceof MapOf m && r.mapValue() && !rel.substring(0, rel.length() - 2).contains("[]")) {
            String path = rel.substring(0, rel.length() - 2);
            CodeBlock value = scalar(w, f, m.value(), r, path);
            if (value == null) {
                return null;
            }
            boolean keepsEmpty = w.rules(f).stream().anyMatch(x -> x instanceof EmptyMap && x.wire != null && WindowWire.relative(w.strip(x.wire), s.prefix()).equals(path));
            return new Leaf(path, CodeBlock.of("$L.map()", value), keepsEmpty ? null
                : CodeBlock.of("x -> x.$N() == null || x.$N().isEmpty() ? null : x.$N()", f.java, f.java, f.java));
        }
        if (rel.isEmpty() || rel.contains("[]") || rel.contains("{}") || r.mapEntry) {
            return null;
        }
        // an axis of a vector, an element of a list
        CodeBlock get = null;
        if (r.element != null) {
            int k = r.element;
            if (t instanceof Vec3) {
                get = CodeBlock.of("x -> x.$N() == null ? null : x.$N().$N()", f.java, f.java, List.of("getX", "getY", "getZ").get(k));
                t = new Scalar(ScalarKind.FLOAT);
            } else if (t instanceof ListOf l) {
                get = CodeBlock.of("x -> x.$N() != null && x.$N().size() > $L ? x.$N().get($L) : null", f.java, f.java, k, f.java, k);
                t = l.element();
            } else {
                return null;
            }
        }
        if (r instanceof Count) {
            get = CodeBlock.of("x -> x.$N() == null ? null : x.$N().size()", f.java, f.java);
            t = new Scalar(ScalarKind.INT);
        }
        CodeBlock codec = scalar(w, f, t, r, rel);
        return codec == null ? null : new Leaf(rel, codec, get);
    }

    /** The codec of a rule of every element onto a list leaf. */
    private static CodeBlock wholeList(WindowWire w, Type t, Rule r) {
        return switch (r) {
            case Identity i -> t instanceof Vec3 ? CodeBlock.of("$T.VEC3", CODEC) : list(w, t);
            case OrderedSet o -> strings(w, t, o.order == null ? CodeBlock.of("$T.orderedSet(null)", CODEC)
                : CodeBlock.of("$T.orderedSet($T.of($L))", CODEC, List.class, CodeBlock.join(o.order.stream().map(v -> CodeBlock.of("$S", v)).toList(), ", ")));
            case HashOrderedSet h -> strings(w, t, CodeBlock.of("$T.HASH_ORDERED", CODEC));
            default -> null;
        };
    }

    /** The leaf a rule decodes from, and its path relative to the node. */
    private record Reader(String path, CodeBlock codec) {
    }

    private static Reader reader(WindowWire w, Field f, Rule r, String prefix) {
        String wire = r.wire == null ? null : w.strip(r.wire);
        if (wire == null || r.mapEntry || wire.contains("{}") || !prefix.isEmpty() && !wire.startsWith(prefix + ".")) {
            return null;
        }
        wire = WindowWire.relative(wire, prefix);
        if (prefix.isEmpty()) {
            String owner = w.sharedOwner(wire.endsWith("[]") ? wire.substring(0, wire.length() - 2) : wire);
            if (owner != null && !owner.equals(w.id())) {
                return null; // another component's leaf: this one only encodes into it
            }
        }
        if (wire.endsWith("[]") && !wire.substring(0, wire.length() - 2).contains("[]") && (r.element == null || r.wholeList())) {
            CodeBlock list = wholeList(w, f.type, r);
            return list == null ? null : new Reader(wire.substring(0, wire.length() - 2), list);
        }
        if (r.nbt == null || r.element != null || wire.contains("[]") || wire.isEmpty() || r instanceof Linear || r instanceof Count) {
            return null;
        }
        CodeBlock codec = scalar(w, f, f.type, r, wire);
        // a table decodes only where no two keys share a leaf
        if (codec != null && (r instanceof Table || r instanceof EnumTable)) {
            Map<String, String> table = r instanceof EnumTable e ? e.table : ((Table) r).table;
            if (r instanceof Table && f.documentedValues != null || table.containsValue(Rule.NOT_SENT)
                || new HashSet<>(table.values()).size() != table.size()) {
                return null;
            }
        }
        return codec == null ? null : new Reader(wire, codec);
    }

    /** A codec of a list of strings for a list field of strings or of an enum's values. */
    private static CodeBlock strings(WindowWire w, Type t, CodeBlock codec) {
        if (t instanceof ListOf l && l.element() instanceof Scalar s && s.kind() == ScalarKind.STRING) {
            return codec;
        }
        if (t instanceof ListOf l && l.element() instanceof EnumRef e && e.type().external == null) {
            ClassName type = enumClass(w, e);
            return CodeBlock.of("$L.xmap(l -> l.stream().map($T::of).toList(), l -> l.stream().map($T::value).toList())", codec, type, type);
        }
        return null;
    }

    private static CodeBlock list(WindowWire w, Type t) {
        if (t instanceof ListOf l && l.element() instanceof Scalar s) {
            return switch (s.kind()) {
                case STRING -> CodeBlock.of("$T.STRINGS", CODEC);
                case INT -> CodeBlock.of("$T.INTS", CODEC);
                case FLOAT -> CodeBlock.of("$T.FLOATS", CODEC);
                case BOOL -> null;
            };
        }
        return strings(w, t, CodeBlock.of("$T.STRINGS", CODEC));
    }

    /**
     * The codec of a rule onto one leaf for a value of type {@code t}: identity, value table (with the fallback of an open
     * enum), affix, Molang, bitset, packed bit, linear number, item descriptor; null if none.
     */
    private static CodeBlock scalar(WindowWire w, Field f, Type t, Rule r, String wire) {
        return switch (r) {
            case Identity i -> identity(w, t, r.nbt);
            case Affix a when "string".equals(r.nbt) -> {
                CodeBlock affix = CodeBlock.of("$T.affix($S, $S)", CODEC, a.prefix, a.suffix);
                yield t instanceof Scalar s && s.kind() == ScalarKind.STRING ? affix
                    : t instanceof EnumRef e && e.type().external == null ? CodeBlock.of("$L.xmap($T::of, $T::value)", affix, enumClass(w, e), enumClass(w, e)) : null;
            }
            case Molang m when "string".equals(r.nbt) && t instanceof Scalar s && s.kind() == ScalarKind.STRING -> CodeBlock.of("$T.MOLANG", CODEC);
            case Bitset bitset -> {
                CodeBlock entries = CodeBlock.join(new TreeMap<>(bitset.bits).entrySet().stream()
                    .map(e -> CodeBlock.of("$T.entry($S, $LL)", Map.class, e.getKey(), e.getValue())).toList(), ", ");
                yield strings(w, t, CodeBlock.of("$T.bits($S, $T.ofEntries($L))", CODEC, r.nbt, Map.class, entries));
            }
            case PackedBits p when t instanceof Scalar s && s.kind() == ScalarKind.BOOL ->
                CodeBlock.of("$T.bit($LL, $LL, $L, $S)", CODEC, p.mask, p.base, p.inverted, r.nbt);
            case Linear linear -> {
                TypeName boxed = ApiSource.typeName(w.component(), t, true);
                CodeBlock number = t instanceof Scalar s && s.kind() == ScalarKind.BOOL ? CodeBlock.of("(v ? 1 : 0)") : CodeBlock.of("(double) v");
                yield CodeBlock.of("$T.<$T>number($S, v -> $L)", CODEC, boxed, r.nbt, linear.expression(number));
            }
            case Count c -> identity(w, t, r.nbt);
            case Descriptor d when !d.writesHolder() && (t instanceof Scalar s && s.kind() == ScalarKind.STRING) ->
                CodeBlock.of("$T.item($L, $S)", CODEC, w.name(), f.path);
            case Table x -> table(w, f, t, r, x.table, f.documentedValues);
            case EnumTable x -> table(w, f, t, r, x.table, null);
            default -> null;
        };
    }

    /** A value table, with the fallback of an open enum's undocumented values where they agree; {@code <not sent>} removes the leaf. */
    private static CodeBlock table(WindowWire w, Field f, Type t, Rule r, Map<String, String> table, List<String> documented) {
        String fallback = null;
        if (documented != null) {
            Set<String> outputs = new TreeSet<>();
            table.forEach((k, v) -> {
                if (!documented.contains(k)) {
                    outputs.add(v);
                }
            });
            fallback = outputs.size() == 1 ? outputs.iterator().next() : null;
        }
        CodeBlock.Builder entries = CodeBlock.builder();
        boolean first = true;
        for (Map.Entry<String, String> e : new TreeMap<>(table).entrySet()) {
            if (fallback != null && !documented.contains(e.getKey()) && e.getValue().equals(fallback)) {
                continue;
            }
            CodeBlock value = e.getValue().equals(Rule.NOT_SENT) ? CodeBlock.of("$T.REMOVE", CODEC) : literal(e.getValue() + " (" + r.nbt + ")");
            entries.add(first ? "" : ", ").add("$T.entry($S, $L)", Map.class, e.getKey(), value);
            first = false;
        }
        CodeBlock map = CodeBlock.of("$T.ofEntries($L)", Map.class, entries.build());
        CodeBlock tail = fallback == null ? map : CodeBlock.of("$L, $L", map, fallback.equals(Rule.NOT_SENT) ? CodeBlock.of("$T.REMOVE", CODEC)
            : literal(fallback + " (" + r.nbt + ")"));
        if (t instanceof EnumRef e && e.type().external == null) {
            ClassName type = enumClass(w, e);
            return CodeBlock.of("$T.<$T>table($T::value, $T::of, $L)", CODEC, type, type, type, tail);
        }
        if (t instanceof EnumRef e) {
            TypeName type = ApiSource.typeName(w.component(), t, true);
            return CodeBlock.of("$T.<$T>table(v -> v.$N(), null, $L)", CODEC, type, e.type().accessor, tail);
        }
        if (t instanceof Scalar s && s.kind() == ScalarKind.BOOL) {
            return CodeBlock.of("$T.<$T>table($T::valueOf, $T::valueOf, $L)", CODEC, Boolean.class, String.class, Boolean.class, tail);
        }
        if (t instanceof Scalar s && s.kind() == ScalarKind.STRING) {
            return CodeBlock.of("$T.<$T>table(v -> v, v -> v, $L)", CODEC, String.class, tail);
        }
        if (t instanceof Scalar s) {
            // a number's key is the number as add-on JSON writes it
            TypeName type = ApiSource.typeName(w.component(), t, true);
            return CodeBlock.of("$T.<$T>table(v -> $T.key(v), null, $L)", CODEC, type, WireSource.WIRE, tail);
        }
        return null;
    }

    private static CodeBlock identity(WindowWire w, Type t, String nbt) {
        if (nbt == null) {
            return null;
        }
        List<String> numeric = List.of("byte", "short", "int", "long", "float", "double");
        if (t instanceof EnumRef e && nbt.equals("string")) {
            if (e.type().external != null) {
                return CodeBlock.of("$T.STRING.<$T>xmap(null, v -> v.$N())", CODEC, ApiSource.typeName(w.component(), t, true), e.type().accessor);
            }
            ClassName type = enumClass(w, e);
            return CodeBlock.of("$T.STRING.xmap($T::of, $T::value)", CODEC, type, type);
        }
        if (t instanceof Scalar s) {
            return switch (s.kind()) {
                case BOOL -> nbt.equals("byte") ? CodeBlock.of("$T.BOOL", CODEC) : numeric.contains(nbt) || nbt.equals("string") ? boolAs(nbt) : null;
                case STRING -> nbt.equals("string") ? CodeBlock.of("$T.STRING", CODEC) : null;
                case INT -> numeric.contains(nbt) ? List.of("byte", "short", "int").contains(nbt) ? CodeBlock.of("$T.$N", CODEC, nbt.toUpperCase(java.util.Locale.ROOT))
                    : CodeBlock.of("$T.intAs($S)", CODEC, nbt) : nbt.equals("string") ? CodeBlock.of("$T.STRING.xmap($T::valueOf, $T::valueOf)", CODEC, Integer.class, String.class) : null;
                case FLOAT -> numeric.contains(nbt) ? nbt.equals("float") ? CodeBlock.of("$T.FLOAT", CODEC) : CodeBlock.of("$T.floatAs($S)", CODEC, nbt)
                    : nbt.equals("string") ? CodeBlock.of("$T.STRING.xmap($T::valueOf, $T::valueOf)", CODEC, Float.class, String.class) : null;
            };
        }
        return null;
    }

    /** A boolean as a number other than a byte, or as its text. Encode only. */
    private static CodeBlock boolAs(String nbt) {
        return nbt.equals("string") ? CodeBlock.of("$T.<$T>table($T::valueOf, $T::valueOf, $T.of(\"true\", \"true\", \"false\", \"false\"))", CODEC,
            Boolean.class, String.class, Boolean.class, Map.class)
            : CodeBlock.of("$T.<$T>number($S, v -> v ? 1 : 0)", CODEC, Boolean.class, nbt);
    }

    private static ClassName enumClass(WindowWire w, EnumRef e) {
        return (ClassName) ApiSource.typeName(w.component(), e, true);
    }
}
