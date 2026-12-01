package dev.opencollab.paletter.tools.generate.component;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.palantir.javapoet.CodeBlock;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Comp;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Field;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Kind;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ListOf;
import dev.opencollab.paletter.tools.generate.component.ApiModel.MapOf;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ObjRef;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ObjType;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Scalar;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ScalarKind;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Type;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Vec3;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Window;
import dev.opencollab.paletter.tools.generate.component.ComponentGenerator.GenerationException;
import dev.opencollab.paletter.tools.model.rule.Constant;
import dev.opencollab.paletter.tools.model.rule.Descriptor;
import dev.opencollab.paletter.tools.model.rule.EmptyMap;
import dev.opencollab.paletter.tools.model.rule.Identity;
import dev.opencollab.paletter.tools.model.rule.Molang;
import dev.opencollab.paletter.tools.model.rule.Rule;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static dev.opencollab.paletter.tools.generate.component.WireSource.NBT_MAP;
import static dev.opencollab.paletter.tools.generate.component.WireSource.TRANSFORMS;
import static dev.opencollab.paletter.tools.generate.component.WireSource.WIRE;
import static dev.opencollab.paletter.tools.generate.component.WireSource.WIRE_NODE;
import static dev.opencollab.paletter.tools.generate.component.WireValues.literal;

/**
 * The body of one protocol window of a component's encoder: the window's constants, then per field its value rules or
 * its absent leaves, then the hand transforms (see {@link WireSource} for the semantics). The window, the leaves fields
 * own in it and the owner of each are fixed when it is made; only the code being written grows.
 */
final class WindowWire {
    private final Comp c;
    /** The window, or null for a component without a mapping. */
    private final Window window;
    /** Whether the encoder is called from outside (a standalone type of the definition core): it handles a null value. */
    private final boolean exposed;
    /** The leaves a transformed field writes in any window of the component ({@link ComponentWire#transformedLeaves}). */
    private final Set<String> transformed;
    /** Value leaves of the window (owned leaves), and the field owning each. */
    private final Set<String> owned = new TreeSet<>();
    private final Map<String, Field> ownerOf = new LinkedHashMap<>();
    /** The owning component of each leaf several components of the kind write ({@link SharedLeaves}). */
    private final Map<String, String> sharedOwners;

    /**
     * Whether the window is the body of a codec ({@code describe(Ops ops, C c)}, {@link CodecFields}): every top-level
     * statement goes through {@code ops}, the write-only code inside {@code ops.derived} or {@code ops.encodeOnly}.
     */
    final boolean codec;
    /** The rules (as JSON) a codec writes through {@code ops.field}: the write-only code leaves them out. */
    final Set<String> suppressed = new java.util.HashSet<>();
    /** The list fields a codec describes through {@code ops.list}: the write-only code leaves their elements out. */
    final Set<String> listed = new java.util.HashSet<>();

    private CodeBlock.Builder b = CodeBlock.builder();
    private int vars;

    /**
     * A top-level piece of a codec window: a field, a constant, a write-only block. The windows of a component are merged unit
     * by unit ({@link ComponentWire}); a unit that is one {@code ops.field} keeps its call without the closing parenthesis
     * ({@code field}), so a condition can be its last argument.
     */
    record Unit(CodeBlock code, CodeBlock field) {
    }

    /** The units of a codec window, cut by {@link #cut}. */
    final List<Unit> units = new ArrayList<>();
    /** The {@code ops.field} call of the unit being written, if it is one. */
    CodeBlock pendingField;

    /** Ends a unit of a codec window; local names start again in each unit, so equal units of two windows are equal text. */
    void cut() {
        CodeBlock unit = b.build();
        if (!unit.isEmpty()) {
            boolean field = pendingField != null && unit.toString().equals(CodeBlock.builder().addStatement("$L)", pendingField).build().toString());
            units.add(new Unit(unit, field ? pendingField : null));
        }
        b = CodeBlock.builder();
        vars = 0;
        pendingField = null;
    }

    WindowWire(Comp c, Window window, boolean exposed, Set<String> transformed, Map<String, String> sharedOwners) {
        this.c = c;
        this.codec = !exposed;
        this.window = window;
        this.exposed = exposed;
        this.transformed = transformed;
        this.sharedOwners = sharedOwners;
        if (window != null && window.sent()) {
            collectOwned(c.root, false);
            collectOwned(c.root, true);
        }
    }

    /** @return the code of the window's encoder; for a codec its {@link #units} too */
    CodeBlock body() {
        CodeBlock code = bodyCode();
        if (!codec) {
            return code;
        }
        cut();
        return CodeBlock.join(units.stream().map(Unit::code).toList(), "");
    }

    private CodeBlock bodyCode() {
        Window w = window;
        if (w != null && !w.sent()) {
            // BDS of these protocols does not send the component (server only, or it rejects it): leave it out, say so.
            // Server only in every protocol, it is no error to use: nothing to report
            if (w.absent()) {
                b.addStatement("$L.drop($L, $S)", ctxVar(), name(), "does not exist in this Bedrock version");
            } else if (c.serverOnly != null && !c.serverOnly.bounded()) {
                b.add("// server only: BDS sends nothing to clients\n");
            } else {
                b.addStatement("$L.drop($L, $S)", ctxVar(), name(), "is not sent to clients (BDS: " + w.status() + ")");
            }
            return b.build();
        }
        if (exposed && w != null) {
            absentObject(w);
        }
        if (w != null) {
            for (Map.Entry<String, String> e : w.constants().entrySet()) {
                String path = strip(e.getKey());
                if (!path.contains("[]") && transformed.stream().noneMatch(leaf -> path.equals(leaf) || path.startsWith(leaf + "."))) {
                    if (codec && shared("out", path) == null) {
                        b.addStatement("ops.constant($S, $L)", path, literal(e.getValue()));
                        cut();
                    } else if (codec) {
                        b.addStatement("ops.derived((ctx, out) -> $L)", putCode("out", path, literal(e.getValue())));
                        cut();
                    } else {
                        put("out", path, literal(e.getValue()));
                    }
                }
            }
        }
        if (c.transform != null) {
            if (codec) {
                CodecFields.transform(this, c.transform, "");
            } else {
                transformCall(c.transform, "out", "c");
            }
            return b.build();
        }
        if (w == null) {
            b.addStatement("$L.drop($L, $S)", ctxVar(), name(), "has no known wire mapping");
            return b.build();
        }
        if (codec) {
            CodecFields.fields(this, c.root);
        } else {
            fields(c.root, "c", "out", "");
        }
        return b.build();
    }

    /**
     * For a standalone type: without it ({@code c} null) the definition gets what BDS sent when its object was left out,
     * the absent values of the object and of each of its fields.
     */
    private void absentObject(Window w) {
        Map<String, String> absent = new TreeMap<>();
        JsonObject fields = w.mapping().has("fields") ? w.mapping().getAsJsonObject("fields") : new JsonObject();
        for (Map.Entry<String, JsonElement> e : fields.entrySet()) {
            JsonObject field = e.getValue().getAsJsonObject();
            if ((e.getKey().equals(c.standalonePath) || e.getKey().startsWith(c.standalonePath + ".")) && field.has("whenAbsent")) {
                field.getAsJsonObject("whenAbsent").entrySet().forEach(a -> {
                    String before = absent.putIfAbsent(a.getKey(), a.getValue().getAsString());
                    if (before != null && !before.equals(a.getValue().getAsString())) {
                        throw new GenerationException(c.id + ": " + a.getKey() + " is " + before + " and " + a.getValue().getAsString()
                            + " without " + c.standalonePath);
                    }
                });
            }
        }
        b.beginControlFlow("if (c == null)");
        absent.forEach((path, value) -> {
            if (value.equals("omitted")) {
                b.addStatement("out.remove($S)", path);
            } else {
                put("out", path, literal(value));
            }
        });
        b.addStatement("return");
        b.endControlFlow();
    }

    /** What a report entry names: the {@code NAME} of the component, or of a standalone type ({@code menu_category}). */
    CodeBlock name() {
        return CodeBlock.of("$T.NAME", ApiSource.className(c));
    }

    /** What a top-level report goes through: {@code ops} in a codec. */
    String ctxVar() {
        return codec ? "ops" : "ctx";
    }

    Window window() {
        return window;
    }

    /** The code of one field as the write-only encoder has it, without {@link #suppressed}. */
    CodeBlock fieldCode(Field f) {
        return fieldCode(f, "c", "");
    }

    /** {@link #fieldCode(Field)} of a field of the record {@code value}, at the wire prefix of its node ({@code a.list[]}). */
    CodeBlock fieldCode(Field f, String value, String prefix) {
        CodeBlock.Builder all = b;
        b = CodeBlock.builder();
        field(f, value, "out", prefix);
        CodeBlock code = b.build();
        b = all;
        return code;
    }

    /** The code of the generic fields of the root's holder rules and transforms, as the write-only encoder has it. */
    CodeBlock code(java.util.function.Consumer<CodeBlock.Builder> body) {
        CodeBlock.Builder all = b;
        b = CodeBlock.builder();
        body.accept(b);
        CodeBlock code = b.build();
        b = all;
        return code;
    }

    /** Whether the generic encoding skips the field at this level (a transform, a holder descriptor, or held leaves). */
    boolean skipped(ObjType o, Field f) {
        Set<String> held = new TreeSet<>();
        for (Field x : o.fields) {
            for (Rule r : rules(x)) {
                if (r instanceof Descriptor d && d.writesHolder()) {
                    d.leaves().forEach(leaf -> held.add(strip(leaf)));
                }
            }
        }
        return f.transform != null || WireRules.writesHolder(window, f) || writesOnly(f, held);
    }

    /** The holder descriptor rules of a field, written from the record that holds it. */
    void holderRules(Field f) {
        holderRules(f, "c", "");
    }

    void holderRules(Field f, String value, String prefix) {
        for (Rule r : rules(f)) {
            if (r instanceof Descriptor d && d.writesHolder()) {
                r.emit(new LeafEmitter(this, f, f.type, CodeBlock.of("$N", value), "out", relative(strip(r.wire), prefix), false));
            }
        }
    }

    /** Whether the write-only code writes a constant rule of the field: what its presence switches on, where no field owns the leaf. */
    boolean presenceConstant(Field f, String wire, String prefix) {
        return (f.form != null || !owned.contains(wire)) && placeable(wire, prefix);
    }

    /** The leaves BDS sends for a scalar field that is not set, relative to the prefix: the literal, or null to leave it out. */
    Map<String, CodeBlock> absentLeaves(Field f, String prefix) {
        Map<String, CodeBlock> leaves = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : WireRules.whenAbsent(window, f).entrySet()) {
            String wire = strip(e.getKey());
            Field owner = ownerOf.get(wire);
            if (owner != null && !within(owner, f) || !placeable(wire, prefix) || leaves.containsKey(relative(wire, prefix))) {
                continue;
            }
            leaves.put(relative(wire, prefix), e.getValue().equals("omitted") ? null : literal(e.getValue()));
        }
        return leaves;
    }

    /** Whether the field writes something when it is set: a value rule, a constant it switches on. */
    boolean unmappedReported(Field f) {
        List<Rule> rules = rules(f);
        if (rules.stream().anyMatch(Rule::writesValue) || rules.stream().anyMatch(x -> x instanceof Constant)) {
            return false;
        }
        JsonObject m = WireRules.mappingOf(window, f);
        return m == null || !m.get("status").getAsString().equals("dropped");
    }

    /** The report of {@link #unmapped}: {@code does not exist in this Bedrock version} or {@code has no known wire mapping}. */
    String unmappedMessage(Field f) {
        JsonObject mapping = WireRules.mappingOf(window, f);
        String json = f.json == null ? f.java : f.path;
        boolean unknown = mapping != null && "rejected".equals(mapping.get("status").getAsString()) && mapping.has("unknownToBds")
            && mapping.get("unknownToBds").getAsBoolean();
        return json + (unknown ? " does not exist in this Bedrock version" : " has no known wire mapping");
    }

    /** @return the owner of a leaf several components write, or null */
    String sharedOwner(String path) {
        return shared("out", path);
    }

    /** A call of a hand transform; it checks the protocol itself where BDS builds differ. */
    void transformCall(String transform, String node, String value) {
        b.addStatement("$T.$N(ctx, $N, $N)", TRANSFORMS, transform, node, value);
    }

    /**
     * Who writes each leaf: the field whose value rule targets it, else the transformed field whose observations touch it.
     * A value rule comes first (the pass with {@code transformed} false): the variants of a transformed field can move a
     * sibling's leaf (they are compared with the control when BDS rejected the base), and the sibling's own rule still
     * writes that leaf.
     */
    private void collectOwned(ObjType o, boolean transformed) {
        for (Field f : o.fields) {
            if (transformed && (f.transform != null || WireRules.writesHolder(window, f))) {
                for (Rule r : Rule.all(WireRules.mappingOf(window, f))) {
                    String wire = strip(r.wire);
                    owned.add(wire);
                    ownerOf.putIfAbsent(wire, f);
                }
                for (String wire : WireRules.whenAbsent(window, f).keySet()) {
                    owned.add(strip(wire));
                    ownerOf.putIfAbsent(strip(wire), f);
                }
            }
            ObjType child = WireRules.objectOf(f.type);
            if (!transformed) {
                for (Rule r : rules(f)) {
                    if (r.writesValue()) {
                        owned.add(strip(r.wire));
                        ownerOf.putIfAbsent(strip(r.wire), f);
                        if (r instanceof Descriptor d) {
                            d.leaves().forEach(leaf -> {
                                owned.add(strip(leaf));
                                ownerOf.putIfAbsent(strip(leaf), f);
                            });
                        }
                    }
                }
                if (child != null && f.type instanceof ListOf) {
                    String list = listPath(child, "");
                    if (list != null) {
                        ownerOf.putIfAbsent(list, f);
                    }
                }
            }
            if (child != null) {
                collectOwned(child, transformed);
            }
        }
    }

    /** Wire paths of traits are relative to their element of {@code traits}. */
    String strip(String wire) {
        return strip(c, wire);
    }

    static String strip(Comp c, String wire) {
        if (c.kind == Kind.TRAIT && wire.startsWith("traits[].")) {
            return wire.substring("traits[].".length());
        }
        return wire;
    }

    /** The value rules of a field in the window; for a vector also those of its x/y/z object form. */
    List<Rule> rules(Field f) {
        List<Rule> rules = new ArrayList<>(WireRules.rulesOf(window, f));
        if (f.type instanceof Vec3) {
            // The x/y/z children of the object form write the same leaves as the elements of the array form
            for (String axis : List.of("x", "y", "z")) {
                for (Rule r : Rule.all(window.field(f.path + "." + axis))) {
                    if (r.writesValue()) {
                        r.element = List.of("x", "y", "z").indexOf(axis);
                        rules.add(r);
                    }
                }
            }
            Map<String, Rule> byLeaf = new LinkedHashMap<>();
            for (Rule r : rules) {
                byLeaf.putIfAbsent(r.wire + " " + r.kind(), r);
            }
            rules = new ArrayList<>(byLeaf.values());
        }
        return rules;
    }

    Comp component() {
        return c;
    }

    String id() {
        return c.id;
    }

    /** The code being written; a {@link LeafEmitter} adds to it. */
    CodeBlock.Builder code() {
        return b;
    }

    /** A fresh local variable name. */
    String local(String prefix) {
        return prefix + (vars++);
    }

    // ---- Fields ------------------------------------------------------------------------------------------------------

    /**
     * @param value the Java expression of the record holding the fields
     * @param node the node variable leaves are written to
     * @param prefix the generic wire path of that node ("" or {@code ...list[]})
     */
    private void fields(ObjType o, String value, String node, String prefix) {
        // The leaves a descriptor written from the holder writes: the fields that only write those need no code of their own
        Set<String> held = new TreeSet<>();
        for (Field f : o.fields) {
            for (Rule r : rules(f)) {
                if (r instanceof Descriptor d && d.writesHolder()) {
                    d.leaves().forEach(leaf -> held.add(strip(leaf)));
                }
            }
        }
        for (Field f : o.fields) {
            if (f.transform == null && !WireRules.writesHolder(window, f) && !writesOnly(f, held)) {
                if (f.type instanceof ApiModel.UnionRef) {
                    throw new GenerationException(c.id + " " + f.path + " takes several forms; name a hand transform for it in HandTransforms");
                }
                field(f, value, node, prefix);
            }
        }
        // Written from the holder last, in field order: they see what the generic rules of their siblings wrote
        Set<String> transformsCalled = new LinkedHashSet<>();
        for (Field f : o.fields) {
            // a hand codec of a codec is called by the codec (CodecFields), not by the write-only code
            if (f.transform != null && !(codec && HandTransforms.CODECS.containsKey(f.transform)) && transformsCalled.add(f.transform)) {
                transformCall(f.transform, node, value);
            }
            for (Rule r : rules(f)) {
                if (r instanceof Descriptor d && d.writesHolder()) {
                    r.emit(new LeafEmitter(this, f, f.type, CodeBlock.of("$N", value), node, relative(strip(r.wire), prefix), false));
                }
            }
        }
    }

    /** Whether the field's value rules write nothing but the leaves. */
    private boolean writesOnly(Field f, Set<String> leaves) {
        List<Rule> written = rules(f).stream().filter(Rule::writesValue).toList();
        return !written.isEmpty() && written.stream().allMatch(r -> leaves.contains(strip(r.wire)));
    }

    private void field(Field f, String owner, String node, String prefix) {
        boolean nullable = ApiSource.nullable(f);
        String read = owner + "." + f.java + "()";
        CodeBlock.Builder all = b;
        int start = vars;
        String var = "v" + (vars++);
        CodeBlock present = presentBlock(f, var, node, prefix);
        // A read used once is written where it is used; one not used at all is not made
        long uses = Pattern.compile("\\b" + var + "\\b").matcher(present.toString()).results().count();
        boolean inline = uses == 0 || uses == 1 && !nullable;
        if (inline) {
            vars = start;
            present = presentBlock(f, read, node, prefix);
        }
        b = CodeBlock.builder();
        if (nullable && f.nullAs != null) {
            nullAsLines(f, node, prefix);
        } else if (nullable) {
            absentLines(f, f, node, prefix, new TreeSet<>());
        }
        CodeBlock absent = b.build();
        b = all;
        if (present.isEmpty() && absent.isEmpty()) {
            vars = start;
            return; // the field writes nothing in this window
        }
        if (!inline) {
            b.addStatement("$T $N = $L", ApiSource.typeName(c, f.type, nullable), var, read);
        }
        if (nullable && present.isEmpty()) {
            b.beginControlFlow("if ($L == null)", read);
            b.add(absent);
            b.endControlFlow();
            return;
        }
        if (nullable) {
            b.beginControlFlow("if ($L != null)", inline ? read : var);
        }
        b.add(present);
        if (nullable) {
            if (!absent.isEmpty()) {
                b.nextControlFlow("else");
                b.add(absent);
            }
            b.endControlFlow();
        }
    }

    private CodeBlock presentBlock(Field f, String var, String node, String prefix) {
        CodeBlock.Builder all = b;
        b = CodeBlock.builder();
        present(f, var, node, prefix);
        CodeBlock present = b.build();
        b = all;
        return present;
    }

    private void present(Field f, String var, String node, String prefix) {
        List<Rule> rules = rules(f);
        boolean form = f.form != null;
        boolean mapped = false;
        for (Rule r : rules) {
            String wire = strip(r.wire);
            if (r instanceof Constant) {
                // what the field's presence switches on, where no other field owns the leaf
                if ((form || !owned.contains(wire)) && placeable(wire, prefix)) {
                    r.emit(new LeafEmitter(this, f, f.type, CodeBlock.of("$N", var), node, relative(wire, prefix), false));
                }
                continue;
            }
            if (!r.writesValue()) {
                continue;
            }
            mapped = true;
            value(f, r, var, node, prefix, wire);
        }
        if (f.type instanceof ObjRef r) {
            fields(r.wire(), var, node, prefix);
            return;
        }
        if (f.type instanceof ListOf l && l.element() instanceof ObjRef r) {
            if (listed.contains(f.path)) {
                return; // the codec's ops.list writes the elements
            }
            String list = listPath(r.wire(), prefix);
            if (list == null) {
                if (!mapped) {
                    unmapped(f, var + ".isEmpty()", var, WireRules.mappingOf(window, f));
                }
                return;
            }
            String rel = relative(list, prefix);
            String element = "e" + (vars++);
            String elementNode = "n" + (vars++);
            b.addStatement("$N.list($S)", node, rel);
            b.beginControlFlow("for ($T $N : $N)", ApiSource.className(c).nestedClass(r.type().name), element, var);
            b.addStatement("$T $N = $N.element($S)", WIRE_NODE, elementNode, node, rel);
            String elementPrefix = list + "[]";
            for (Map.Entry<String, String> e : window.constants().entrySet()) {
                String path = strip(e.getKey());
                if (path.startsWith(elementPrefix + ".") && !path.substring(elementPrefix.length() + 1).contains("[]")) {
                    put(elementNode, path.substring(elementPrefix.length() + 1), literal(e.getValue()));
                }
            }
            fields(r.wire(), element, elementNode, elementPrefix);
            b.endControlFlow();
            return;
        }
        if (!mapped && rules.stream().noneMatch(x -> x instanceof Constant)) {
            JsonObject m = WireRules.mappingOf(window, f);
            String status = m == null ? "none" : m.get("status").getAsString();
            if (!status.equals("dropped")) {
                unmapped(f, null, var, m);
            }
        }
    }

    /**
     * The report of a field the window cannot send: always for a value without a default, else for a value other than the
     * default (the default is what the record holds when nothing was set) or a non-empty list.
     *
     * @param var     the field's value (a local or the accessor call)
     * @param mapping the field's mapping in the window, or null
     */
    private void unmapped(Field f, String emptyCheck, String var, JsonObject mapping) {
        String json = f.json == null ? f.java : f.path;
        // BDS of this window does not know the member (it rejects a definition with it), as opposed to no capture showing it
        boolean unknown = mapping != null && "rejected".equals(mapping.get("status").getAsString()) && mapping.has("unknownToBds")
            && mapping.get("unknownToBds").getAsBoolean();
        String message = json + (unknown ? " does not exist in this Bedrock version" : " has no known wire mapping");
        CodeBlock condition = null;
        if (emptyCheck != null) {
            condition = CodeBlock.of("!$L", emptyCheck);
        } else if (f.defaultValue != null) {
            CodeBlock literal = ApiSource.literal(c, f.type, f.defaultValue);
            condition = ApiSource.primitive(f) ? CodeBlock.of("$L != $L", var, literal) : CodeBlock.of("!$T.equals($L, $L)", Objects.class, var, literal);
        }
        if (condition != null) {
            b.beginControlFlow("if ($L)", condition);
        }
        b.addStatement("ctx.drop($L, $S)", name(), message);
        if (condition != null) {
            b.endControlFlow();
        }
    }

    /** The wire list a list field's elements go to: the list part of any rule of a field inside the element. */
    String listPath(ObjType element, String prefix) {
        int depth = prefix.isEmpty() ? 0 : prefix.split("\\[]", -1).length - 1;
        for (String wire : allWires(element)) {
            if (!prefix.isEmpty() && !wire.startsWith(prefix + ".")) {
                continue;
            }
            int at = -1;
            int from = 0;
            for (int i = 0; i <= depth; i++) {
                at = wire.indexOf("[]", from);
                if (at < 0) {
                    break;
                }
                from = at + 2;
            }
            if (at > 0) {
                return wire.substring(0, at);
            }
        }
        return null;
    }

    private List<String> allWires(ObjType o) {
        List<String> wires = new ArrayList<>();
        for (Field f : o.fields) {
            for (Rule r : WireRules.rulesOf(window, f)) {
                wires.add(strip(r.wire));
            }
            ObjType child = WireRules.objectOf(f.type);
            if (child != null) {
                wires.addAll(allWires(child));
            }
        }
        return wires;
    }

    private static boolean placeable(String wire, String prefix) {
        if (!prefix.isEmpty() && !wire.startsWith(prefix + ".")) {
            return false;
        }
        String rel = prefix.isEmpty() ? wire : wire.substring(prefix.length() + 1);
        return !rel.contains("[]");
    }

    static String relative(String wire, String prefix) {
        return prefix.isEmpty() ? wire : wire.equals(prefix) ? "" : wire.substring(prefix.length() + 1);
    }

    private void value(Field f, Rule r, String var, String node, String prefix, String wire) {
        Type t = f.type;
        CodeBlock expr = CodeBlock.of("$N", var);
        // A rule of every element of a list leaf (wire ends with []) onto a list of scalars or a vector: the leaf is the list
        if (r.wholeList() && wire.endsWith("[]") && (t instanceof ListOf l && !(l.element() instanceof ObjRef) || t instanceof Vec3)) {
            String listWire = wire.substring(0, wire.length() - 2);
            checkPlaceable(f, listWire, prefix);
            emit(r, new LeafEmitter(this, f, t, expr, node, relative(listWire, prefix), true));
            return;
        }
        // A list of scalars sent as a list of objects that hold each value under one key ({name})
        int element = wire.lastIndexOf("[].");
        if (t instanceof ListOf l && !(l.element() instanceof ObjRef) && r instanceof Identity && element > 0
            && !wire.substring(element + 3).contains("[]") && !wire.substring(element + 3).contains(".")) {
            String listWire = wire.substring(0, element);
            checkPlaceable(f, listWire, prefix);
            String x = "x" + (vars++);
            b.addStatement("$N.list($S)", node, relative(listWire, prefix));
            b.beginControlFlow("for ($T $N : $N)", ApiSource.typeName(c, l.element(), true), x, var);
            b.addStatement("$N.element($S).put($S, $L)", node, relative(listWire, prefix), wire.substring(element + 3),
                WireValues.convert(c.id + " " + f.path, l.element(), CodeBlock.of("$N", x), r.nbt));
            b.endControlFlow();
            return;
        }
        // A map whose keys reach the wire (wire ends with {}): one leaf per entry
        if (t instanceof MapOf m && wire.endsWith("{}") && r.mapValue()) {
            String mapWire = wire.substring(0, wire.length() - 2);
            checkPlaceable(f, mapWire, prefix);
            if (rules(f).stream().anyMatch(x -> x instanceof EmptyMap && strip(x.wire).equals(mapWire))) {
                b.beginControlFlow("if ($N.isEmpty())", var);
                put(node, relative(mapWire, prefix), CodeBlock.of("$T.EMPTY", NBT_MAP));
                b.endControlFlow();
            }
            String e = "x" + (vars++);
            b.beginControlFlow("for ($T<$T, $T> $N : $N.entrySet())", Map.Entry.class, String.class, ApiSource.typeName(c, m.value(), true), e, var);
            CodeBlock entry = WireValues.convert(c.id + " " + f.path, m.value(), CodeBlock.of("$N.getValue()", e), r.nbt);
            b.addStatement("$N.put($S + $N.getKey(), $L)", node, relative(mapWire, prefix) + ".", e,
                r instanceof Molang ? CodeBlock.of("$T.molang($L)", WIRE, entry) : entry);
            b.endControlFlow();
            return;
        }
        checkPlaceable(f, wire, prefix);
        boolean guarded = false;
        if (r.element != null) {
            int k = r.element;
            if (t instanceof Vec3) {
                expr = CodeBlock.of("$N.$N()", var, List.of("getX", "getY", "getZ").get(k));
                t = new Scalar(ScalarKind.FLOAT);
            } else if (t instanceof ListOf l) {
                b.beginControlFlow("if ($N.size() > $L)", var, k);
                guarded = true;
                expr = CodeBlock.of("$N.get($L)", var, k);
                t = l.element();
            }
        }
        if (r.nbt == null) {
            throw new GenerationException(c.id + " " + f.path + ": the rule for " + wire + " has no NBT type");
        }
        emit(r, new LeafEmitter(this, f, t, expr, node, relative(wire, prefix), false));
        if (guarded) {
            b.endControlFlow();
        }
    }

    /** A rule's code; for a rule a codec encodes through {@code ops.field} only its checks ({@link Rule#emitChecks}). */
    private void emit(Rule r, LeafEmitter e) {
        if (suppressed.contains(r.toString())) {
            r.emitChecks(e);
        } else {
            r.emit(e);
        }
    }

    private void checkPlaceable(Field f, String wire, String prefix) {
        if (!placeable(wire, prefix)) {
            throw new GenerationException("list depth mismatch: " + c.id + " " + f.path + " writes " + wire + " from "
                + (prefix.isEmpty() ? "the component" : prefix) + "; name a transform for it in HandTransforms");
        }
    }

    // ---- Absent fields -----------------------------------------------------------------------------------------------

    /** Whether a field is the subject or inside it. */
    private static boolean within(Field field, Field subject) {
        if (field == subject) {
            return true;
        }
        ObjType child = WireRules.objectOf(subject.type);
        if (child == null) {
            return false;
        }
        for (Field f : child.fields) {
            if (within(field, f)) {
                return true;
            }
        }
        return false;
    }

    /** For null, what the documented value null stands for writes (api.json externalEnums nullAs). */
    private void nullAsLines(Field f, String node, String prefix) {
        for (Rule r : rules(f)) {
            if (!r.writesValue()) {
                continue;
            }
            String value = r.evaluate(new JsonPrimitive(f.nullAs));
            if (value == null) {
                throw new GenerationException(c.id + " " + f.path + ": the " + r.kind() + " rule writes nothing for " + f.nullAs);
            }
            String wire = strip(r.wire);
            if (placeable(wire, prefix)) {
                put(node, relative(wire, prefix), literal(value));
            }
        }
    }

    private void absentLines(Field subject, Field f, String node, String prefix, Set<String> decided) {
        for (Map.Entry<String, String> e : WireRules.whenAbsent(window, f).entrySet()) {
            String wire = strip(e.getKey());
            // What BDS sends for another field's leaf when this one is omitted is that field's business
            Field owner = ownerOf.get(wire);
            if (owner != null && !within(owner, subject)) {
                continue;
            }
            if (!placeable(wire, prefix) || !decided.add(wire)) {
                continue;
            }
            String rel = relative(wire, prefix);
            if (e.getValue().equals("omitted")) {
                b.addStatement("$L", removeCode(node, rel));
            } else {
                put(node, rel, literal(e.getValue()));
            }
        }
        ObjType child = f.type instanceof ObjRef r ? r.wire() : null;
        if (child != null) {
            for (Field cf : child.fields) {
                if (cf.transform == null && !WireRules.writesHolder(window, cf)) {
                    absentLines(subject, cf, node, prefix, decided);
                }
            }
        }
    }

    void put(String node, String path, CodeBlock value) {
        b.addStatement("$L", putCode(node, path, value));
    }

    /**
     * The expression that writes a leaf: {@code own} or {@code putUnowned} for a leaf several components write
     * ({@link SharedLeaves}), so the owner's value wins whatever the order of the components; else {@code put}.
     */
    CodeBlock putCode(String node, String path, CodeBlock value) {
        String owner = shared(node, path);
        String method = owner == null ? "put" : owner.equals(c.id) ? "own" : "putUnowned";
        return CodeBlock.of("$N.$N($S, $L)", node, method, path, value);
    }

    /** The expression that removes a leaf; fails for a leaf several components write, whose removal has no owner rule. */
    CodeBlock removeCode(String node, String path) {
        if (shared(node, path) != null) {
            throw new GenerationException(c.id + " removes " + path + ", a leaf several components write (SharedLeaves): which"
                + " of them wins is open");
        }
        return CodeBlock.of("$N.remove($S)", node, path);
    }

    /** @return the owner of a leaf several components write, or null; leaves are shared only at the component's top node */
    private String shared(String node, String path) {
        return node.equals("out") ? sharedOwners.get(path) : null;
    }
}
