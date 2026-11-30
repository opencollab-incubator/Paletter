package dev.opencollab.paletter.tools.verify;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The markdown report of an {@code update} run, also the body of the CI issue and pull request. Checks have a status;
 * {@link Status#FAIL} (an assertion or a step failed) and {@link Status#DIFF} (something differs from the committed data)
 * decide the exit code.
 * <p>
 * Only what failed, differs or needs a decision is shown ("Needs attention"), then what the build changed; everything
 * else, run metadata included, is collapsed, so the visible part (and the CI report hash) does not change from run to run.
 */
public final class Report {
    public enum Status {
        PASS("Pass"), DIFF("Changed"), FAIL("Failed"), SKIP("Skipped"), INFO("Info");

        /** How the report shows it. */
        final String label;

        Status(String label) {
            this.label = label;
        }
    }

    private record Check(Status status, String name, String detail, List<Evidence> evidence) {
    }

    /** Collapsed lines that back a check or a decision. */
    private record Evidence(String summary, List<String> lines) {
    }

    /** A decision; {@code owner} is the check it acts on, shown on the same line, or null. */
    private record Decision(String text, List<Evidence> evidence, Check owner) {
    }

    private static final int SECTION_LIMIT = 200;
    /** Longer decisions show their start and collapse the full text. */
    private static final int DECISION_LIMIT = 200;
    /** Longer details of the checks table are cut. */
    private static final int CELL_LIMIT = 100;

    public final Map<String, String> header = new LinkedHashMap<>();
    private final List<Check> checks = new ArrayList<>();
    private final Map<String, List<String>> sections = new LinkedHashMap<>();
    private final Map<String, Map<String, List<String>>> changes = new LinkedHashMap<>();
    public final List<String> wireChanges = new ArrayList<>();
    private final List<Decision> decisions = new ArrayList<>();
    public final List<String> repoChanges = new ArrayList<>();
    /** A history check ({@code update --against}): the build compared with. */
    public String against;
    /** A history check: what was checked against the bundled data instead of the build compared with, and why. */
    public final List<String> notCompared = new ArrayList<>();
    /** A history check: what a reader of the comparison has to know that is no difference (another protocol). */
    public final List<String> againstNotes = new ArrayList<>();
    private final String title;
    /** The command that wrote the report: its generated marker. */
    public String generatedBy;
    /** The line under the title: the build, its protocol and the codec used (see {@code CaptureStage#versionLine}). */
    public String versionLine;

    public Report(String title) {
        this.title = title;
    }

    public void check(Status status, String name, String detail) {
        checks.add(new Check(status, name, detail, new ArrayList<>()));
        System.out.println("[" + status + "] " + name + (detail.isEmpty() ? "" : ": " + detail));
    }

    /** Collapsed evidence of the last check: under it when it needs attention, else with the other details. */
    public void evidence(String summary, Collection<String> lines) {
        if (checks.isEmpty()) {
            section(summary, lines);
            return;
        }
        checks.getLast().evidence.add(new Evidence(summary, List.copyOf(lines)));
    }

    public void fail(String name, Throwable error) {
        StringWriter trace = new StringWriter();
        error.printStackTrace(new PrintWriter(trace));
        check(Status.FAIL, name, error.toString());
        evidence("Stack trace", List.of("```", trace.toString().strip(), "```"));
    }

    /** A decision for a human. */
    public void decision(String text) {
        decision(text, null, List.of());
    }

    /** A decision for a human, with a collapsed list that backs it. */
    public void decision(String text, String summary, Collection<String> lines) {
        decisions.add(new Decision(text, backing(summary, lines), null));
    }

    /** The decision about the last check: on its line when it needs attention, so the two are one entry. */
    public void action(String text) {
        action(text, null, List.of());
    }

    /** What to do about the last check, with a collapsed list that backs it. */
    public void action(String text, String summary, Collection<String> lines) {
        decisions.add(new Decision(text, backing(summary, lines), checks.isEmpty() ? null : checks.getLast()));
    }

    private static List<Evidence> backing(String summary, Collection<String> lines) {
        return lines.isEmpty() ? List.of() : List.of(new Evidence(summary, List.copyOf(lines)));
    }

    public boolean hasDecisions() {
        return !decisions.isEmpty();
    }

    /** A collapsed section with the details. */
    public void section(String title, Collection<String> lines) {
        sections.computeIfAbsent(title, t -> new ArrayList<>()).addAll(lines);
    }

    /** What changed: counts per part of the diff, each part collapsed. Identical diffs are left out. */
    public void diff(String title, Diff diff) {
        diff(title, diff.lines());
    }

    /** What changed, as lists by part (e.g. {@code new blocks}). */
    public void diff(String title, Map<String, List<String>> parts) {
        if (parts.values().stream().anyMatch(entries -> !entries.isEmpty())) {
            changes.put(title, parts);
        }
    }

    public boolean failed() {
        return checks.stream().anyMatch(check -> check.status == Status.FAIL);
    }

    private static final String GENERATED_PREFIX = "<!-- Generated by `";
    private static final String GENERATED_SUFFIX = "` (tools Update). Do not edit by hand. -->";

    /** The command a rendered report names in its generated marker (its first line), or null if the line is none. */
    public static String generatedCommand(String firstLine) {
        if (!firstLine.startsWith(GENERATED_PREFIX) || !firstLine.endsWith(GENERATED_SUFFIX)) {
            return null;
        }
        return firstLine.substring(GENERATED_PREFIX.length(), firstLine.length() - GENERATED_SUFFIX.length());
    }

    /** What differs from the committed data: every changed check, as {@code name: detail}. */
    public List<String> changes() {
        return checks.stream().filter(check -> check.status == Status.DIFF).map(check -> check.name + ": " + check.detail).toList();
    }

    public boolean differs() {
        return checks.stream().anyMatch(check -> check.status == Status.DIFF) || !wireChanges.isEmpty() || !repoChanges.isEmpty();
    }

    /** The one line under the title, e.g. {@code Failed: 2 failures, 3 changes, 1 decision needed} or {@code OK: no changes}. */
    public String verdict() {
        long failures = checks.stream().filter(check -> check.status == Status.FAIL).count();
        long diffs = checks.stream().filter(check -> check.status == Status.DIFF).count();
        List<String> parts = new ArrayList<>();
        if (failures > 0) {
            parts.add(count(failures, "failure", "failures"));
        }
        if (diffs > 0) {
            parts.add(count(diffs, "change", "changes"));
        }
        if (!decisions.isEmpty()) {
            parts.add(count(decisions.size(), "decision", "decisions") + " needed");
        }
        if (parts.isEmpty() && !repoChanges.isEmpty()) {
            parts.add(count(repoChanges.size(), "repository file", "repository files") + " changed");
        }
        if (parts.isEmpty()) {
            return "OK: no changes";
        }
        return (failures > 0 ? "Failed: " : "Changed: ") + String.join(", ", parts);
    }

    public String render() {
        StringBuilder out = new StringBuilder();
        if (generatedBy != null) {
            out.append(GENERATED_PREFIX).append(generatedBy).append(GENERATED_SUFFIX).append("\n\n");
        }
        out.append("# ").append(title).append("\n\n");
        if (versionLine != null) {
            out.append(versionLine).append("\n\n");
        }
        out.append(verdict()).append("\n\n");
        if (against != null) {
            // A history check: whether this build's captures are the same as the earlier build's, and what differs
            out.append("## Changes against ").append(against).append("\n\n");
            List<String> changes = changes();
            if (changes.isEmpty()) {
                out.append(failed() ? "Not decided: the run failed.\n\n" : "None: every compared check is the same, version stamps aside.\n\n");
            }
            changes.forEach(change -> out.append("- ").append(oneLine(change)).append('\n'));
            out.append('\n');
            againstNotes.forEach(note -> out.append("Note: ").append(oneLine(note)).append("\n\n"));
            if (!notCompared.isEmpty()) {
                out.append("Not compared with ").append(against).append(" (checked against the bundled data version only):\n\n");
                notCompared.forEach(line -> out.append("- ").append(oneLine(line)).append('\n'));
                out.append('\n');
            }
        }

        List<Check> attention = checks.stream().filter(check -> check.status == Status.FAIL || check.status == Status.DIFF).toList();
        if (!attention.isEmpty() || !decisions.isEmpty()) {
            out.append("## Needs attention\n\n");
            for (Check check : attention) {
                List<Decision> actions = decisions.stream().filter(decision -> decision.owner == check).toList();
                out.append("- ").append(check.status.label).append(": **").append(check.name).append("**")
                    .append(check.detail.isEmpty() ? "" : ": " + oneLine(check.detail));
                if (!actions.isEmpty()) {
                    out.append("; to do: ").append(String.join("; ", actions.stream().map(decision -> oneLine(decision.text)).toList()));
                }
                out.append('\n');
                check.evidence.forEach(evidence -> details(out, evidence.summary, evidence.lines, "  "));
                actions.forEach(decision -> decision.evidence.forEach(evidence -> details(out, evidence.summary, evidence.lines, "  ")));
            }
            for (Decision decision : decisions) {
                if (attention.contains(decision.owner)) {
                    continue;
                }
                String text = oneLine(decision.text);
                List<Evidence> evidence = new ArrayList<>(decision.evidence);
                if (text.length() > DECISION_LIMIT) {
                    int cut = text.lastIndexOf(' ', DECISION_LIMIT);
                    evidence.addFirst(new Evidence("Full text", List.of(text)));
                    text = text.substring(0, cut > 0 ? cut : DECISION_LIMIT) + " ...";
                }
                out.append("- To do: ").append(text).append('\n');
                evidence.forEach(e -> details(out, e.summary, e.lines, "  "));
            }
            out.append('\n');
        }

        if (!changes.isEmpty()) {
            out.append("## What changed\n\n");
            changes.forEach((name, parts) -> {
                List<String> counts = new ArrayList<>();
                parts.forEach((part, entries) -> {
                    if (!entries.isEmpty()) {
                        counts.add(entries.size() + " " + part);
                    }
                });
                out.append("- **").append(name).append("**: ").append(String.join(", ", counts)).append('\n');
                parts.forEach((part, entries) -> {
                    if (!entries.isEmpty()) {
                        List<String> lines = new ArrayList<>();
                        entries.stream().limit(SECTION_LIMIT).forEach(entry -> lines.add("- `" + entry.replace("`", "'") + "`"));
                        if (entries.size() > SECTION_LIMIT) {
                            lines.add("- ... " + (entries.size() - SECTION_LIMIT) + " more");
                        }
                        details(out, part + " (" + entries.size() + ")", lines, "  ");
                    }
                });
            });
            out.append('\n');
        }

        out.append("## Details\n\n");
        long passed = checks.stream().filter(check -> check.status == Status.PASS).count();
        List<String> table = new ArrayList<>(List.of("| Status | Check | Detail |", "|---|---|---|"));
        for (Check check : checks) {
            table.add("| " + check.status.label + " | " + check.name + " | " + terse(oneLine(check.detail)).replace("|", "\\|") + " |");
        }
        details(out, "All checks (" + passed + " passed)", table, "");
        if (!header.isEmpty()) {
            List<String> run = new ArrayList<>(List.of("| Item | Value |", "|---|---|"));
            header.forEach((key, value) -> run.add("| " + key + " | " + oneLine(value).replace("|", "\\|") + " |"));
            details(out, "Run", run, "");
        }
        if (!repoChanges.isEmpty()) {
            details(out, "Repository files (" + repoChanges.size() + ")", repoChanges.stream().map(change -> "- " + change).toList(), "");
        }
        for (Check check : checks) {
            if (check.status != Status.FAIL && check.status != Status.DIFF) {
                check.evidence.forEach(evidence -> details(out, check.name + ": " + evidence.summary, evidence.lines, ""));
            }
        }
        sections.forEach((name, lines) -> details(out, name, lines, ""));
        return out.toString().replaceAll("\n{3,}", "\n\n");
    }

    /** A collapsed block; {@code indent} keeps it inside a list item. */
    private static void details(StringBuilder out, String summary, List<String> lines, String indent) {
        out.append(indent).append("<details><summary>").append(summary.replace("<", "&lt;")).append("</summary>\n\n");
        lines.forEach(line -> out.append(line.isEmpty() ? "" : indent + line).append('\n'));
        out.append('\n').append(indent).append("</details>\n\n");
    }

    /** A table cell stays short: the start of longer text (the console and the evidence sections have all of it). */
    private static String terse(String text) {
        if (text.length() <= CELL_LIMIT) {
            return text;
        }
        int cut = text.lastIndexOf(' ', CELL_LIMIT);
        return text.substring(0, cut > 0 ? cut : CELL_LIMIT) + " ...";
    }

    private static String oneLine(String text) {
        return text.replace("\r", "").replace("\n", " ");
    }

    private static String count(long n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }

    public void write(Path file) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Files.writeString(file, render(), StandardCharsets.UTF_8);
    }
}
