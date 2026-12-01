package dev.opencollab.paletter.tools.generate.component;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Comp;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Kind;
import dev.opencollab.paletter.tools.model.MappingWindows;

import javax.lang.model.element.Modifier;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Writes the internal encoders with JavaPoet: per component a class with the inferred rules of each protocol window as
 * straight line code over the component ({@code internal.component.item.FoodWire}, {@code internal.component.block.FrictionWire},
 * ...; one {@link ComponentWire} per component, one {@link WindowWire} per window), per kind the dispatch over them
 * ({@code ItemWire}, {@code BlockWire}, {@code TraitWire}), and {@code ComponentIndex} ({@link IndexSource}).
 * <p>
 * Semantics of a window's mapping, per object level: the component's {@code constants} first; then every field in docs
 * order. A set field writes its value rules (identity, linear, table, affix, bitset, count) and the constants its presence
 * switches on (only for leaves no field owns: the others follow their owner); an unset field writes its {@code whenAbsent}
 * leaves (its own and its children's, never another field's). A field named in {@link HandTransforms} calls its hand
 * transform instead, with the record that holds it, after the generic fields of that record.
 */
final class WireSource {
    static final String PKG = "dev.opencollab.paletter.internal.component";
    static final ClassName WIRE = ClassName.get(PKG, "Wire");
    static final ClassName WIRE_NODE = ClassName.get(PKG, "WireNode");
    static final ClassName WIRE_CONTEXT = ClassName.get(PKG, "WireContext");
    static final ClassName TRANSFORMS = ClassName.get(PKG, "Transforms");
    static final ClassName WIRE_WRITER = ClassName.get(PKG, "EncoderOps");
    static final ClassName WIRE_READER = ClassName.get(PKG, "DecoderOps");
    static final ClassName NBT_MAP = ClassName.get("org.cloudburstmc.nbt", "NbtMap");

    private WireSource() {
    }

    static void write(ApiModel model, Map<String, String> files) {
        // leaf -> the name of its owning component, every kind (ComponentIndex.OWNERS)
        Map<String, String> owned = new java.util.TreeMap<>();
        for (Kind kind : Kind.values()) {
            files.put(PKG.replace('.', '/') + "/" + wireClass(kind) + ".java", ApiSource.file(PKG, kindClass(kind, model)));
            Map<String, String> owners = SharedLeaves.owners(model, kind);
            owners.forEach((leaf, id) -> {
                String name = model.components.stream().filter(c -> c.id.equals(id)).findFirst().orElseThrow().name;
                if (owned.containsKey(leaf) && !owned.get(leaf).equals(name)) {
                    throw new ComponentGenerator.GenerationException(leaf + " is owned by " + owned.get(leaf) + " and " + name + " (two kinds)");
                }
                owned.put(leaf, name);
            });
            for (Comp c : model.components.stream().filter(c -> c.kind == kind).toList()) {
                String pkg = pkg(kind);
                TypeSpec type = new ComponentWire(c, c.standalone, owners, model.dataVersions).type();
                // A codec says its versions and experiments as Conditions over the ComponentIndex versions: until(V26_40)
                String source = c.standalone ? ApiSource.file(pkg, type) : com.palantir.javapoet.JavaFile.builder(pkg, type)
                    .addFileComment("$L", ApiSource.HEADER).indent("    ").skipJavaLangImports(true)
                    .addStaticImport(ComponentWire.CONDITION, "*").addStaticImport(ClassName.get(PKG, "ComponentIndex"), "*").build().toString();
                files.put(pkg.replace('.', '/') + "/" + type.name() + ".java", source);
            }
        }
        files.put(PKG.replace('.', '/') + "/ComponentIndex.java", ApiSource.file(PKG, IndexSource.index(model, owned)));
        if (!model.traitStates.isEmpty()) {
            files.put(PKG.replace('.', '/') + "/TraitStateTable.java", ApiSource.file(PKG, TraitStateSource.table(model)));
        }
    }

    static String wireClass(Kind kind) {
        return switch (kind) {
            case ITEM -> "ItemWire";
            case BLOCK -> "BlockWire";
            case TRAIT -> "TraitWire";
        };
    }

    /** @return the package of the component encoders of a kind */
    static String pkg(Kind kind) {
        return PKG + "." + kind.name().toLowerCase(Locale.ROOT);
    }

    private static TypeSpec kindClass(Kind kind, ApiModel model) {
        List<Comp> members = model.components.stream().filter(c -> c.kind == kind && !c.standalone).toList();
        ClassName iface = ClassName.get(kind.pkg(), kind.iface());
        TypeSpec.Builder type = TypeSpec.classBuilder(wireClass(kind)).addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addJavadoc("Writes the generated {@link $T} types through their encoder classes ({@code $L.<Component>Wire}). Not API.\n",
                iface, pkg(kind))
            .addAnnotation(model.removedComponents.stream().anyMatch(c -> c.kind == kind)
                ? AnnotationSpec.builder(SuppressWarnings.class).addMember("value", "{$S, $S, $S}", "unused", "deprecation", "removal").build()
                : AnnotationSpec.builder(SuppressWarnings.class).addMember("value", "{$S, $S}", "unused", "deprecation").build())
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build());
        CodeBlock.Builder dispatch = CodeBlock.builder().beginControlFlow("switch (component)");
        for (Comp c : members) {
            dispatch.addStatement("case $T c -> $T.describe(new $T(ctx, out, $T.NAME), c)", ApiSource.className(c), ComponentWire.className(c),
                WIRE_WRITER, ApiSource.className(c));
        }
        // A component that left the model (StandIns): every palette leaves its stand-in out, with a report warning
        for (Comp c : model.removedComponents.stream().filter(c -> c.kind == kind).toList()) {
            dispatch.addStatement("case $T c -> ctx.drop($T.NAME, $S)", ApiSource.className(c), ApiSource.className(c),
                "was removed from Bedrock (a deprecated stand-in)");
        }
        if (kind == Kind.ITEM || kind == Kind.BLOCK) {
            dispatch.addStatement("case $T c -> $T.write(c, ctx, out)", ClassName.get(kind.pkg(), ApiSource.wireOnly(kind)),
                ClassName.get(PKG, "WireOnlyWire"));
        }
        // The sealed type's sentinel (ApiSource#sentinelName) has no instances
        dispatch.addStatement("default -> throw new $T(component.toString())", IllegalArgumentException.class);
        dispatch.endControlFlow();
        type.addMethod(MethodSpec.methodBuilder("write").addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addJavadoc("Writes a component into {@code out}: the item components compound, the block's {@code components}, or for a\n"
                + "trait its element of {@code traits}.\n")
            .addParameter(ApiSource.nonNull(iface), "component").addParameter(ApiSource.nonNull(WIRE_CONTEXT), "ctx")
            .addParameter(ApiSource.nonNull(WIRE_NODE), "out").addCode(dispatch.build()).build());
        CodeBlock.Builder read = CodeBlock.builder().beginControlFlow("return switch (name)");
        for (Comp c : members) {
            read.addStatement("case $T.NAME -> $T.describe(ops, null)", ApiSource.className(c), ComponentWire.className(c));
        }
        read.addStatement("default -> null");
        read.endControlFlow("");
        type.addMethod(MethodSpec.methodBuilder("read").addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addJavadoc("Reads a component back from what BDS sent ({@link $T}); null for a name without a codec or a value\n"
                + "that does not build (the reader says why).\n", WIRE_READER)
            .returns(ApiSource.nullable(iface))
            .addParameter(ApiSource.nonNull(ClassName.get(String.class)), "name").addParameter(ApiSource.nonNull(WIRE_READER), "ops")
            .addCode(read.build()).build());
        if (kind == Kind.ITEM || kind == Kind.BLOCK) {
            type.addMethod(envelope(kind, model));
        }
        return type.build();
    }

    /** The statements that write envelope leaves ({@code omitted}: a leaf an experiment overlay removes). */
    private static void leaves(CodeBlock.Builder body, JsonObject leaves, ApiModel model) {
        for (Map.Entry<String, JsonElement> leaf : leaves.entrySet()) {
            if (leaf.getKey().equals("molangVersion") && !model.molangVersions.isEmpty()) {
                // what the controls send is the main pack's: the pack's engine version decides (molangVersions)
                body.addStatement("out.put($S, $T.molangVersion(ctx.minEngineVersion()))", leaf.getKey(), ClassName.get(PKG, "ComponentIndex"));
            } else if (leaf.getValue().getAsString().equals("omitted")) {
                body.addStatement("out.remove($S)", leaf.getKey());
            } else {
                body.addStatement("out.put($S, $L)", leaf.getKey(), WireValues.literal(leaf.getValue().getAsString()));
            }
        }
    }

    /**
     * {@code envelope(ctx, out)}: the leaves of the kind's {@code envelope} in {@code mappings.json}, per protocol window
     * (the oldest window also holds for older protocols, like the windows of a component).
     */
    private static MethodSpec envelope(Kind kind, ApiModel model) {
        JsonArray windows = model.envelope.getOrDefault(kind == Kind.ITEM ? "item" : "block", new JsonArray());
        CodeBlock.Builder body = CodeBlock.builder();
        if (windows.size() > 1) {
            body.addStatement("int protocol = ctx.protocol()");
        }
        // Newest window first: each holds from its first protocol on
        for (int i = windows.size() - 1; i >= 0; i--) {
            JsonObject window = windows.get(i).getAsJsonObject();
            if (windows.size() > 1) {
                int since = window.getAsJsonArray("protocols").get(0).getAsInt();
                if (i == windows.size() - 1) {
                    body.beginControlFlow("if (protocol >= $L)", since);
                } else if (i > 0) {
                    body.nextControlFlow("else if (protocol >= $L)", since);
                } else {
                    body.nextControlFlow("else");
                }
            }
            leaves(body, window.getAsJsonObject("leaves"), model);
            // What a toggle the palette enables changes: the captures have one toggle on at a time, so every enabled one is applied
            // over the window; two that set a leaf differently fail instead of the later one winning
            if (window.has(MappingWindows.EXPERIMENTS)) {
                Map<String, JsonObject> overlays = new java.util.TreeMap<>();
                window.getAsJsonObject(MappingWindows.EXPERIMENTS).asMap().forEach((toggle, overlay) -> overlays.put(toggle, overlay.getAsJsonObject().getAsJsonObject("leaves")));
                for (String[] conflict : OverlayMerge.leafConflicts(overlays)) {
                    body.beginControlFlow("if (ctx.experiment($S) && ctx.experiment($S))", conflict[0], conflict[1]);
                    body.addStatement("throw new $T($S)", IllegalStateException.class, "the experiments " + conflict[0] + " and " + conflict[1]
                        + " change " + conflict[2] + " differently; what they do together was never captured, enable one of them");
                    body.endControlFlow();
                }
                for (Map.Entry<String, JsonElement> overlay : new java.util.TreeMap<>(window.getAsJsonObject(MappingWindows.EXPERIMENTS).asMap()).entrySet()) {
                    body.beginControlFlow("if (ctx.experiment($S))", overlay.getKey());
                    leaves(body, overlay.getValue().getAsJsonObject().getAsJsonObject("leaves"), model);
                    body.endControlFlow();
                }
            }
        }
        if (windows.size() > 1) {
            body.endControlFlow();
        }
        return MethodSpec.methodBuilder("envelope").addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addJavadoc("Writes what BDS sends for every custom " + (kind == Kind.ITEM ? "item, relative to its components compound"
                : "block, relative to its block property data") + ",\nwhatever the definition says ({@code envelope} of "
                + "{@code data/model/mappings.json}: what every control variant of\nthe spec captures sends alike). The description "
                + "and the components write over it.\n")
            .addParameter(ApiSource.nonNull(WIRE_CONTEXT), "ctx").addParameter(ApiSource.nonNull(WIRE_NODE), "out")
            .addCode(body.build()).build();
    }
}
