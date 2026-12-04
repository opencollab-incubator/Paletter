package dev.opencollab.paletter.tools.generate.component;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Comp;
import dev.opencollab.paletter.tools.generate.component.ApiModel.EnumRef;
import dev.opencollab.paletter.tools.generate.component.ApiModel.EnumType;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Field;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ListOf;
import dev.opencollab.paletter.tools.generate.component.ApiModel.MapOf;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ObjRef;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ObjType;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Scalar;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ScalarKind;
import dev.opencollab.paletter.tools.generate.component.ApiModel.States;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Type;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Vec3;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Window;
import dev.opencollab.paletter.tools.generate.component.ComponentGenerator.GenerationException;
import dev.opencollab.paletter.tools.generate.component.ModelFields.DocField;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The Java type of each field: scalars, enums, objects, lists, maps and unions, from the docs' types and the api.json decisions.
 */
final class TypeBuilder {
    private final Hand hand;
    private final ApiModel model;
    private final Limits limits;
    private final Unions unions;

    TypeBuilder(Hand hand, ApiModel model, Limits limits) {
        this.hand = hand;
        this.model = model;
        this.limits = limits;
        this.unions = new Unions(hand, model, this);
    }

    List<Field> children(Comp c, String prefix, List<DocField> fields, ObjType owner) {
        List<Field> out = new ArrayList<>();
        for (DocField f : fields) {
            if (f.path.equals("[]") || f.path.equals("{}") || f.path.equals(prefix)) {
                continue;
            }
            String parent = ModelFields.parent(f.path);
            if (!parent.equals(prefix) || (prefix.isEmpty() && f.path.startsWith("[]"))) {
                continue;
            }
            out.add(field(c, f, fields, owner));
        }
        return out;
    }

    Field field(Comp c, DocField d, List<DocField> fields, ObjType owner) {
        Field f = new Field();
        f.path = d.path;
        f.json = ModelFields.token(d.path);
        f.java = hand.history.name("fields", c.id + ":" + d.path, JavaNames.camel(f.json), hand.apiString("fields", c.id + ":" + d.path));
        JavaNames.javaName(f.java, c.id + " " + d.path);
        f.doc = d.doc;
        f.minFormat = d.minFormat;
        f.sincePreview = c.sincePreview != null ? null : Windows.sincePreview(model, c, w -> {
            JsonObject field = w.field(c.standalone ? c.standalonePath + "." + d.path : d.path);
            return field == null || !field.has("status") ? null : field.get("status").getAsString();
        });
        // A standalone type's fields are below its object in the definition's mappings (menu_category.category)
        f.mappingKey = c.standalone ? c.standalonePath + "." + d.path : d.path;
        f.transform = hand.transform(c.id, d.path);
        f.descriptor = hand.apiString("descriptors", c.id + ":" + d.path);
        f.type = type(c, d, fields);
        if (f.type instanceof EnumRef r && r.type().external != null) {
            JsonObject external = hand.api("externalEnums").getAsJsonObject(c.id + ":" + d.path);
            f.nullAs = external.has("nullAs") ? external.get("nullAs").getAsString() : null;
        }
        if (isOpenEnum(c, d) && !d.enumValues.isEmpty() && f.type instanceof Scalar s && s.kind() == ScalarKind.STRING) {
            f.documentedValues = d.enumValues.stream().map(JsonElement::getAsString).toList();
        } else if (f.type instanceof EnumRef r && r.type().external == null) {
            // An open value class takes any string too: a table rule may know what BDS sends for the others
            f.documentedValues = r.type().values;
        }
        f.docsDefault = d.defaultValue;
        String feedbackPath = c.standalone ? hand.standalonePrefix(c.id) + "." + d.path : d.path;
        List<String> notes = hand.notes(c, feedbackPath);
        // Required unless BDS accepted the field's omission (it then knows what to send): in the newest window with a result
        Window evidence = c.evidence(d.path);
        JsonObject observed = evidence == null ? null : evidence.field(d.path);
        boolean omissionAccepted = observed != null && observed.has("whenAbsent");
        boolean optional = hand.listed("optional", c.id + ":" + d.path);
        f.required = !optional && f.nullAs == null && (d.required || (notes.contains("required") && !omissionAccepted));
        limits.limits(c, f, feedbackPath, d.range, d.enumValues, observed);
        return f;
    }

    Type type(Comp c, DocField d, List<DocField> fields) {
        String override = hand.apiString("types", c.id + ":" + d.path);
        List<JsonObject> types = d.types;
        if (override != null) {
            if (override.equals("states")) {
                return new States();
            }
            if (override.startsWith("component:")) {
                return new ApiModel.ComponentRef(override.substring("component:".length()));
            }
            types = List.of(ModelFields.parseType(override));
        }
        JsonObject union = hand.api("unions").has(c.id + ":" + d.path) ? hand.api("unions").getAsJsonObject(c.id + ":" + d.path) : null;
        if (union != null && union.has("name")) {
            return unions.unionType(c, d, fields, types, union);
        }
        if (union != null && union.has("use")) {
            // one type, or the types kept of several (["object", "string"]: the object with its string shorthand)
            types = union.get("use").isJsonArray()
                ? union.getAsJsonArray("use").asList().stream().map(t -> ModelFields.parseType(t.getAsString())).toList()
                : List.of(ModelFields.parseType(union.get("use").getAsString()));
        }
        if (override != null && override.startsWith("component:")) {
            return new ApiModel.ComponentRef(override.substring("component:".length()));
        }
        boolean hasChildren = fields.stream().anyMatch(f -> ModelFields.parent(f.path).equals(d.path) || ModelFields.parent(f.path).equals(d.path + "[]"));
        if (types.size() > 1) {
            List<String> kinds = types.stream().map(ModelFields::typeString).toList();
            boolean vecChildren = fields.stream().filter(f -> ModelFields.parent(f.path).equals(d.path)).map(f -> ModelFields.token(f.path)).toList().equals(List.of("x", "y", "z"));
            if (vecChildren && kinds.stream().anyMatch(k -> k.equals("vec3") || k.equals("array<number>"))) {
                c.usesVec3 = true;
                return new Vec3();
            }
            JsonObject object = types.stream().filter(t -> t.get("type").getAsString().equals("object")).findFirst().orElse(null);
            JsonObject array = types.stream().filter(t -> t.get("type").getAsString().equals("array") && t.has("items")
                && t.getAsJsonObject("items").get("type").getAsString().equals("object")).findFirst().orElse(null);
            List<JsonObject> scalars = types.stream().filter(t -> isScalar(t.get("type").getAsString())).toList();
            if (array != null && fields.stream().anyMatch(f -> ModelFields.parent(f.path).equals(d.path + "[]"))) {
                // [{...}] next to shorthand forms of one entry: the list is the type
                return single(c, d, array, fields);
            }
            if (object != null && hasChildren && types.stream().allMatch(x -> isScalar(x.get("type").getAsString())
                || x.get("type").getAsString().equals("object") || x.get("type").getAsString().equals("map"))) {
                ObjRef ref = (ObjRef) single(c, d, object, fields);
                if (!scalars.isEmpty()) {
                    // The scalar alternative is a shorthand of one child
                    ref.type().shorthand = unions.unionShorthand(c, d, ref.type(), union);
                    ref.type().shorthandType = scalars.getFirst().get("type").getAsString();
                }
                return ref;
            }
            JsonObject map = types.stream().filter(t -> t.get("type").getAsString().equals("map")).findFirst().orElse(null);
            if (map != null && !hasChildren && kinds.stream().allMatch(k -> k.equals("object") || k.startsWith("map<"))) {
                // An object without documented fields next to a typed map: the map
                return single(c, d, map, fields);
            }
            if (kinds.contains("string") && kinds.stream().allMatch(k -> k.equals("string") || k.startsWith("map<string"))) {
                return scalarType(c, "string", JavaNames.camel(ModelFields.token(d.path)), d.enumValues, d.path);
            }
            throw new GenerationException("ambiguous union: " + c.id + " " + d.path + " is " + String.join(" | ", kinds)
                + "; settle it in api.json unions");
        }
        return single(c, d, types.getFirst(), fields);
    }

    static boolean isScalar(String type) {
        return switch (type) {
            case "string", "boolean", "integer", "number", "molang" -> true;
            default -> false;
        };
    }

    Type single(Comp c, DocField d, JsonObject t, List<DocField> fields) {
        String type = t.get("type").getAsString();
        String name = JavaNames.camel(ModelFields.token(d.path));
        return switch (type) {
            case "boolean", "integer", "number", "string" -> scalarType(c, type, name, enumValuesOf(c, d), d.path);
            case "vec3" -> {
                c.usesVec3 = true;
                yield new Vec3();
            }
            case "object" -> {
                boolean children = fields.stream().anyMatch(f -> ModelFields.parent(f.path).equals(d.path));
                if (!children) {
                    throw new GenerationException(c.id + " " + d.path + " is an object without documented fields; type it in api.json types");
                }
                ObjType o = new ObjType();
                o.path = d.path;
                o.name = typeName(c, d.path, t.has("ref") ? t.get("ref").getAsString() : null);
                o.doc = d.doc;
                o.fields.addAll(children(c, d.path, fields, o));
                o.blockDescriptor = blockDescriptor(c.id + ":" + d.path);
                register(c, o);
                yield new ObjRef(o);
            }
            case "array" -> {
                JsonObject items = t.getAsJsonObject("items");
                String itemType = items.get("type").getAsString();
                if (itemType.equals("object")) {
                    ObjType o = new ObjType();
                    o.path = d.path + "[]";
                    o.name = typeName(c, d.path + "[]", items.has("ref") ? items.get("ref").getAsString() : null);
                    o.doc = d.doc;
                    o.fields.addAll(children(c, d.path + "[]", fields, o));
                    if (o.fields.isEmpty()) {
                        throw new GenerationException(c.id + " " + d.path + " is a list of objects without documented fields; type it in api.json types");
                    }
                    o.blockDescriptor = blockDescriptor(c.id + ":" + d.path + "[]");
                    register(c, o);
                    yield new ListOf(new ObjRef(o));
                }
                if (itemType.equals("any") || itemType.equals("array")) {
                    throw new GenerationException("unsupported type: " + c.id + " " + d.path + " is " + ModelFields.typeString(t) + "; exclude or type it in api.json");
                }
                yield new ListOf(scalarType(c, itemType, name, enumValuesOf(c, d), d.path));
            }
            case "map" -> {
                JsonObject items = t.getAsJsonObject("items");
                String itemType = items.get("type").getAsString();
                if (!isScalar(itemType)) {
                    throw new GenerationException("unsupported type: " + c.id + " " + d.path + " is " + ModelFields.typeString(t) + "; exclude or type it in api.json");
                }
                yield new MapOf(scalarType(c, itemType, name, List.of()));
            }
            default -> throw new GenerationException("unsupported type: " + c.id + " " + d.path + " is " + ModelFields.typeString(t) + "; exclude or type it in api.json");
        };
    }

    boolean blockDescriptor(String key) {
        return hand.listed("blockDescriptors", key);
    }

    /**
     * The values a field's enum is made of: none for an open enum, and none where api.json {@code types} calls the field a
     * {@code string} (the Java type is the one named there, a String; {@code *.tint_method} has the docs' values in the
     * model, the same field of the single faces does not).
     */
    List<JsonElement> enumValuesOf(Comp c, DocField d) {
        return isOpenEnum(c, d) || "string".equals(hand.apiString("types", c.id + ":" + d.path)) ? List.of() : d.enumValues;
    }

    /** api.json {@code openEnums}: BDS takes (and answers) strings the docs do not list, so the field is a string. */
    boolean isOpenEnum(Comp c, DocField d) {
        return hand.listed("openEnums", c.id + ":" + d.path);
    }

    /** A scalar type without documented values (a value form, a union's form). */
    Type scalarType(Comp c, String type, String fieldName, List<JsonElement> enumValues) {
        if (!enumValues.isEmpty()) {
            throw new GenerationException(c.id + " " + fieldName + ": documented values need the field's path");
        }
        return scalarType(c, type, fieldName, enumValues, null);
    }

    /** @param path the JSON path of the field, the identity of its value class in {@code api-history.json} */
    Type scalarType(Comp c, String type, String fieldName, List<JsonElement> enumValues, String path) {
        return switch (type) {
            case "boolean" -> new Scalar(ScalarKind.BOOL);
            case "integer" -> new Scalar(ScalarKind.INT);
            case "number" -> new Scalar(ScalarKind.FLOAT);
            // a Molang expression with its optional version: an api.json type of a string field, never the docs'
            case "molang" -> new ApiModel.MolangRef();
            case "string" -> {
                if (enumValues.isEmpty()) {
                    yield new Scalar(ScalarKind.STRING);
                }
                yield new EnumRef(enumType(c, JavaNames.pascal(fieldName), enumValues, path));
            }
            default -> throw new GenerationException("unsupported type: " + c.id + " " + fieldName + " is " + type);
        };
    }

    /**
     * api.json {@code externalEnums}: the field takes a hand-written enum, not a generated value class. Its constants are
     * named like generated ones; the documented value {@code nullAs} is null in Java, so the enum need not have it.
     */
    static EnumType externalEnum(String key, List<JsonElement> values, JsonObject external) {
        EnumType e = new EnumType();
        e.external = external.get("class").getAsString();
        e.name = e.external.substring(e.external.lastIndexOf('.') + 1);
        e.accessor = external.get("accessor").getAsString();
        for (JsonElement value : values) {
            e.values.add(value.getAsString());
            e.constants.add(JavaNames.constant(value.getAsString()));
        }
        if (e.values.isEmpty()) {
            throw new GenerationException(key + ": an external enum needs the documented values");
        }
        return e;
    }

    EnumType enumType(Comp c, String computed, List<JsonElement> values, String path) {
        String key = c.id + ":" + path;
        if (hand.api("externalEnums").has(key)) {
            return externalEnum(key, values, hand.api("externalEnums").getAsJsonObject(key));
        }
        String name = hand.history.name("enums", key, computed, hand.apiString("enums", c.id + ":" + computed));
        List<String> strings = values.stream().map(JsonElement::getAsString).toList();
        EnumType existing = c.enums.get(name);
        if (existing != null) {
            if (existing.values.equals(strings)) {
                return existing;
            }
            throw new GenerationException("name collision: " + c.id + " has two enums named " + name + " with different values; rename one in api.json enums");
        }
        EnumType e = new EnumType();
        e.name = name;
        Set<String> constants = new LinkedHashSet<>();
        for (String value : strings) {
            String constant = hand.history.name("constants", key + "=" + value, JavaNames.constant(value), null);
            if (!constants.add(constant)) {
                throw new GenerationException("name collision: " + c.id + " enum " + name + " has two values named " + constant);
            }
            e.values.add(value);
            e.constants.add(constant);
        }
        // A value that left the docs keeps its recorded constant, deprecated (docs/architecture.md, "API evolution")
        for (Map.Entry<String, JsonElement> recorded : new TreeMap<>(hand.history.recordedSection("constants").asMap()).entrySet()) {
            String value = recorded.getKey().startsWith(key + "=") ? recorded.getKey().substring(key.length() + 1) : null;
            if (value == null || strings.contains(value)) {
                continue;
            }
            String constant = recorded.getValue().getAsString();
            if (!constants.add(constant)) {
                throw new GenerationException("name collision: " + c.id + " enum " + name + " has two values named " + constant
                    + " (one of them, " + value + ", left the docs and keeps its constant)");
            }
            e.removedValues.add(value);
            e.removedConstants.add(constant);
            System.out.println("warning: " + recorded.getKey() + " (" + name + "." + constant + ") left the docs: kept as a @Deprecated constant");
        }
        c.enums.put(name, e);
        return e;
    }

    String typeName(Comp c, String path, String ref) {
        String renamed = hand.apiString("types", c.id + ":" + path + "#name");
        if (renamed == null && hand.in.api().has("typeNames") && hand.in.api().getAsJsonObject("typeNames").has(c.id + ":" + path)) {
            renamed = hand.in.api().getAsJsonObject("typeNames").get(c.id + ":" + path).getAsString();
        }
        return hand.history.name("types", c.id + ":" + path, renamed != null ? renamed : computedTypeName(c, path, ref), renamed);
    }

    private static String computedTypeName(Comp c, String path, String ref) {
        if (ref != null) {
            String cleaned = ref.replaceAll("\\s*\\(.*\\)", "").trim();
            if (!cleaned.isEmpty() && cleaned.matches("[A-Za-z][A-Za-z0-9 ]*")) {
                return JavaNames.pascal(cleaned.replace(' ', '_'));
            }
        }
        String t = path.endsWith("[]") ? ModelFields.token(path.substring(0, path.length() - 2)) : ModelFields.token(path);
        if (t.isEmpty() || t.equals("[]")) {
            t = "entry";
        }
        if (!t.matches("[A-Za-z][A-Za-z0-9_]*")) {
            throw new GenerationException(c.id + " " + path + " has no usable type name; set one in api.json typeNames");
        }
        return JavaNames.pascal(t);
    }

    void register(Comp c, ObjType o) {
        // Same name: allowed only for the same structure (merged later)
        c.allTypes.add(o);
        limits.orders(c, o);
        limits.conflicts(c, o);
        limits.forms(c, o);
    }
}
