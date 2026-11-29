package dev.opencollab.paletter.tools.model.docs;

import org.commonmark.ext.front.matter.YamlFrontMatterBlock;
import org.commonmark.ext.front.matter.YamlFrontMatterExtension;
import org.commonmark.ext.gfm.tables.TableBlock;
import org.commonmark.ext.gfm.tables.TableCell;
import org.commonmark.ext.gfm.tables.TableHead;
import org.commonmark.ext.gfm.tables.TableRow;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.node.BlockQuote;
import org.commonmark.node.BulletList;
import org.commonmark.node.Heading;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.ListItem;
import org.commonmark.node.Node;
import org.commonmark.node.OrderedList;
import org.commonmark.node.Paragraph;
import org.commonmark.node.SourceSpan;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A creator docs page, parsed with commonmark (GitHub tables, YAML front matter) into a flat list of sections, one per
 * heading. The parser reads the page's raw text: cells, notes and paragraphs keep their Markdown ({@code `code`},
 * {@code [Title](#anchor)} links to the section of a nested type), which the docs parser cleans itself.
 */
public final class Markdown {
    private static final Parser PARSER = Parser.builder()
        .extensions(List.of(TablesExtension.create(), YamlFrontMatterExtension.create()))
        .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)
        .build();

    public final String file;
    public final List<Section> sections = new ArrayList<>();
    private final List<String> source;

    /** A heading and what follows it up to the next heading of any level. */
    public final class Section {
        public final int level;
        public final String title;
        public final String slug;
        /** The raw lines of the section, the heading's own line excluded. */
        public final List<String> lines = new ArrayList<>();
        public final int index;
        private final List<Node> blocks = new ArrayList<>();

        Section(int level, String title, int index) {
            this.level = level;
            this.title = title;
            this.slug = slug(title);
            this.index = index;
        }

        /** Tables of this section only (not of subsections), each as a list of rows keyed by lower case header. */
        public List<List<Map<String, String>>> tables() {
            List<List<Map<String, String>>> tables = new ArrayList<>();
            for (Node block : blocks) {
                if (!(block instanceof TableBlock table)) {
                    continue;
                }
                List<String> header = null;
                List<Map<String, String>> rows = new ArrayList<>();
                for (Node part = table.getFirstChild(); part != null; part = part.getNext()) {
                    for (Node row = part.getFirstChild(); row != null; row = row.getNext()) {
                        List<String> cells = cells((TableRow) row);
                        if (part instanceof TableHead) {
                            header = cells.stream().map(c -> c.toLowerCase(Locale.ROOT)).toList();
                            continue;
                        }
                        Map<String, String> values = new LinkedHashMap<>();
                        for (int i = 0; i < header.size(); i++) {
                            values.put(header.get(i), i < cells.size() ? cells.get(i) : "");
                        }
                        rows.add(values);
                    }
                }
                tables.add(rows);
            }
            return tables;
        }

        /** Text of the notes ({@code > [!Note]} blocks), one string per note. */
        public List<String> notes() {
            List<String> notes = new ArrayList<>();
            for (Node block : blocks) {
                if (!(block instanceof BlockQuote quote)) {
                    continue;
                }
                StringBuilder current = new StringBuilder();
                for (Node child = quote.getFirstChild(); child != null; child = child.getNext()) {
                    for (String line : raw(child).split("\n")) {
                        String text = line.trim();
                        if (text.matches("(?i)\\[!(note|important|tip|warning|caution)]")) {
                            add(notes, current);
                        } else {
                            current.append(text).append(' ');
                        }
                    }
                }
                add(notes, current);
            }
            return notes;
        }

        /** Paragraph text (no tables, notes, code blocks or bullets), joined with spaces. */
        public String text() {
            StringBuilder text = new StringBuilder();
            for (Node block : blocks) {
                if (block instanceof Paragraph || block instanceof OrderedList || block instanceof HtmlBlock) {
                    for (String line : raw(block).split("\n")) {
                        String trimmed = line.trim();
                        if (!trimmed.isEmpty() && !trimmed.startsWith("**JSON path:**")) {
                            text.append(trimmed).append(' ');
                        }
                    }
                }
            }
            return text.toString().trim();
        }

        /** The first line of every bullet ({@code - x}), nested ones included. */
        public List<String> bullets() {
            List<String> bullets = new ArrayList<>();
            for (Node block : blocks) {
                if (block instanceof BulletList list) {
                    bullets(list, bullets);
                }
            }
            return bullets;
        }

        private void bullets(BulletList list, List<String> out) {
            for (Node item = list.getFirstChild(); item instanceof ListItem; item = item.getNext()) {
                Node first = item.getFirstChild();
                if (first != null) {
                    out.add(raw(first).split("\n")[0].trim());
                }
                for (Node child = first; child != null; child = child.getNext()) {
                    if (child instanceof BulletList nested) {
                        bullets(nested, out);
                    }
                }
            }
        }
    }

    public Markdown(String file, String content) {
        this.file = file;
        this.source = content.replace("\r\n", "\n").lines().toList();
        Node document = PARSER.parse(String.join("\n", source));
        Section current = new Section(0, "", 0);
        sections.add(current);
        int next = frontMatterEnd(source);
        for (Node block = document.getFirstChild(); block != null; block = block.getNext()) {
            if (block instanceof YamlFrontMatterBlock) {
                continue;
            }
            int first = block.getSourceSpans().getFirst().getLineIndex();
            if (block instanceof Heading heading) {
                current.lines.addAll(source.subList(next, first));
                current = new Section(heading.getLevel(), raw(heading).replaceFirst("^#+", "").trim(), sections.size());
                sections.add(current);
                next = first + 1;
                continue;
            }
            current.blocks.add(block);
        }
        current.lines.addAll(source.subList(Math.min(next, source.size()), source.size()));
    }

    /** The section with this anchor, or null. */
    public Section anchor(String anchor) {
        String slug = anchor.startsWith("#") ? anchor.substring(1) : anchor;
        for (Section section : sections) {
            if (section.slug.equals(slug)) {
                return section;
            }
        }
        return null;
    }

    /** The section and its subsections (until the next heading of the same or a higher level). */
    public List<Section> subtree(Section section) {
        List<Section> subtree = new ArrayList<>();
        subtree.add(section);
        for (int i = section.index + 1; i < sections.size(); i++) {
            Section next = sections.get(i);
            if (next.level <= section.level) {
                break;
            }
            subtree.add(next);
        }
        return subtree;
    }

    /** The first heading of a level, or null. */
    public Section first(int level) {
        return sections.stream().filter(s -> s.level == level).findFirst().orElse(null);
    }

    /** Anchors as the docs site generates them: lower case, punctuation dropped, spaces to dashes. */
    public static String slug(String title) {
        String lower = title.toLowerCase(Locale.ROOT).replace("\\", "").trim();
        StringBuilder slug = new StringBuilder();
        for (char c : lower.toCharArray()) {
            if (Character.isLetterOrDigit(c) || c == '-' || c == '_') {
                slug.append(c);
            } else if (c == ' ') {
                slug.append('-');
            }
        }
        return slug.toString();
    }

    /** The raw Markdown of the cells of a row, {@code \|} unescaped. */
    private List<String> cells(TableRow row) {
        List<String> cells = new ArrayList<>();
        for (Node cell = row.getFirstChild(); cell instanceof TableCell; cell = cell.getNext()) {
            cells.add(raw(cell).replace("\\|", "|").trim());
        }
        return cells;
    }

    /** The source text of a node, its lines joined with {@code \n}. */
    private String raw(Node node) {
        StringBuilder text = new StringBuilder();
        for (SourceSpan span : node.getSourceSpans()) {
            if (!text.isEmpty()) {
                text.append('\n');
            }
            String line = source.get(span.getLineIndex());
            text.append(line, span.getColumnIndex(), Math.min(line.length(), span.getColumnIndex() + span.getLength()));
        }
        return text.toString();
    }

    /** The first line after the front matter ({@code ---} to {@code ---}), 0 if there is none. */
    private static int frontMatterEnd(List<String> lines) {
        if (!lines.isEmpty() && lines.getFirst().trim().equals("---")) {
            for (int i = 1; i < lines.size(); i++) {
                if (lines.get(i).trim().equals("---")) {
                    return i + 1;
                }
            }
        }
        return 0;
    }

    private static void add(List<String> notes, StringBuilder note) {
        if (!note.isEmpty()) {
            notes.add(note.toString().trim());
        }
        note.setLength(0);
    }
}
