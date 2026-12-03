package dev.opencollab.paletter.tools.generate.component;

import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The value tables, bit maps and value sets of one codec class as named constants, each written once and named after its
 * leaf ({@code item_properties.allow_off_hand} -> {@code ALLOW_OFF_HAND}; a longer name where another value has the short
 * one), so every window that has it refers to it by name.
 */
final class CodecConstants {
    static final TypeName TABLE = ParameterizedTypeName.get(Map.class, String.class, Object.class);
    static final TypeName BITS = ParameterizedTypeName.get(Map.class, String.class, Long.class);
    static final TypeName VALUES = ParameterizedTypeName.get(Set.class, String.class);
    /** {@code Map.of} takes up to ten entries; past that {@code Map.ofEntries}. */
    private static final int MAP_OF = 10;

    private record Constant(TypeName type, CodeBlock init, Set<String> keys) {
    }

    private final Map<String, Constant> byName = new LinkedHashMap<>();

    /** @return the name of a map constant of these entries (keys to literals), named after its leaf */
    String map(String leaf, TypeName type, Map<String, CodeBlock> entries) {
        List<CodeBlock> parts = new ArrayList<>();
        entries.forEach((k, v) -> parts.add(entries.size() <= MAP_OF ? CodeBlock.of("$S, $L", k, v) : CodeBlock.of("$T.entry($S, $L)", Map.class, k, v)));
        CodeBlock init = CodeBlock.of(entries.size() <= MAP_OF ? "$T.of($L)" : "$T.ofEntries($L)", Map.class, CodeBlock.join(parts, ", "));
        return name(leaf, new Constant(type, init, Set.copyOf(entries.keySet())));
    }

    /** @return {@code MAP.keySet()} of a map constant of exactly these keys, else a set constant named after the field */
    CodeBlock values(String field, Set<String> values) {
        for (Map.Entry<String, Constant> e : byName.entrySet()) {
            if (e.getValue().keys() != null && e.getValue().keys().equals(values)) {
                return CodeBlock.of("$N.keySet()", e.getKey());
            }
        }
        CodeBlock init = CodeBlock.of("$T.of($L)", Set.class, CodeBlock.join(values.stream().map(v -> CodeBlock.of("$S", v)).toList(), ", "));
        return CodeBlock.of("$N", name(field + "_values", new Constant(VALUES, init, null)));
    }

    private String name(String leaf, Constant constant) {
        List<String> segments = segments(leaf);
        String name = null;
        for (int n = 1; n <= segments.size(); n++) {
            name = String.join("_", segments.subList(segments.size() - n, segments.size()));
            if (fits(name, constant)) {
                return name;
            }
        }
        for (int i = 2; ; i++) {
            if (fits(name + "_" + i, constant)) {
                return name + "_" + i;
            }
        }
    }

    private boolean fits(String name, Constant constant) {
        Constant there = byName.putIfAbsent(name, constant);
        return there == null || there.type().equals(constant.type()) && there.init().toString().equals(constant.init().toString());
    }

    /** The segments of a leaf as constant names: {@code minecraft:wearable.slot[]} -> {@code MINECRAFT_WEARABLE}, {@code SLOT}. */
    static List<String> segments(String leaf) {
        return Arrays.stream(leaf.replace("[]", "").replace("{}", "").split("\\."))
            .map(s -> s.replaceAll("[^A-Za-z0-9]+", "_").replaceAll("([a-z0-9])([A-Z])", "$1_$2").replaceAll("^_|_$", "").toUpperCase(Locale.ROOT))
            .filter(s -> !s.isEmpty()).map(s -> Character.isDigit(s.charAt(0)) ? "_" + s : s).toList();
    }

    /** @return the constants {@code code} refers to, as private static final fields */
    List<FieldSpec> fields(String code) {
        List<FieldSpec> fields = new ArrayList<>();
        byName.forEach((name, constant) -> {
            if (Pattern.compile("\\b" + name + "\\b").matcher(code).find()) {
                fields.add(FieldSpec.builder(constant.type(), name, Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL).initializer(constant.init()).build());
            }
        });
        return fields;
    }
}
