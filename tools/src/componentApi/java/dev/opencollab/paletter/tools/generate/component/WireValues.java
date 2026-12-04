package dev.opencollab.paletter.tools.generate.component;

import com.palantir.javapoet.CodeBlock;
import dev.opencollab.paletter.tools.generate.component.ApiModel.EnumRef;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Scalar;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ScalarKind;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Type;
import dev.opencollab.paletter.tools.generate.component.ComponentGenerator.GenerationException;

import static dev.opencollab.paletter.tools.generate.component.WireSource.NBT_MAP;
import static dev.opencollab.paletter.tools.generate.component.WireSource.WIRE;

/**
 * The typed literals of {@code mappings.json} as Java.
 */
final class WireValues {
    private WireValues() {
    }

    /** A {@code value (type)} literal of mappings.json as Java. */
    static CodeBlock literal(String typed) {
        int at = typed.lastIndexOf(" (");
        if (at < 0 || !typed.endsWith(")")) {
            throw new GenerationException("not a typed wire value: " + typed);
        }
        String value = typed.substring(0, at);
        String type = typed.substring(at + 2, typed.length() - 1);
        return switch (type) {
            case "byte" -> CodeBlock.of("(byte) $L", Long.parseLong(value));
            case "short" -> CodeBlock.of("(short) $L", Long.parseLong(value));
            case "int" -> CodeBlock.of("$L", Long.parseLong(value));
            case "long" -> CodeBlock.of("$LL", Long.parseLong(value));
            case "float" -> CodeBlock.of("$L", Docs.floatLiteral(Double.parseDouble(value)));
            case "double" -> CodeBlock.of("$Ld", Double.parseDouble(value));
            case "string" -> CodeBlock.of("$S", value);
            case "compound" -> {
                if (!value.equals("{}")) {
                    throw new GenerationException("only empty compounds can be literals: " + typed);
                }
                yield CodeBlock.of("$T.EMPTY", NBT_MAP);
            }
            default -> {
                if (type.startsWith("list<") && value.equals("[]")) {
                    yield CodeBlock.of("$T.EMPTY_LIST", WIRE);
                }
                throw new GenerationException("unsupported wire literal: " + typed);
            }
        };
    }
}
