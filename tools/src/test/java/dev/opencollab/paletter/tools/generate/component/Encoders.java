package dev.opencollab.paletter.tools.generate.component;

import java.util.Map;
import java.util.TreeMap;

/** The generated encoders of one kind, for tests that look for what they write: the dispatch, then each component's class. */
final class Encoders {
    private static final String PKG = "dev/opencollab/paletter/internal/component/";

    private Encoders() {
    }

    static String item(Map<String, String> files) {
        return of(files, "Item", "item");
    }

    static String block(Map<String, String> files) {
        return of(files, "Block", "block");
    }

    /** @return the encoder class of one component, e.g. {@code item/WidgetWire.java} */
    static String component(Map<String, String> files, String path) {
        String source = files.get(PKG + path);
        if (source == null) {
            throw new AssertionError("no encoder " + path + " in " + new TreeMap<>(files).keySet());
        }
        return source;
    }

    private static String of(Map<String, String> files, String kind, String pkg) {
        StringBuilder all = new StringBuilder(files.get(PKG + kind + "Wire.java"));
        new TreeMap<>(files).forEach((path, source) -> {
            if (path.startsWith(PKG + pkg + "/")) {
                all.append('\n').append(source);
            }
        });
        return all.toString();
    }
}
