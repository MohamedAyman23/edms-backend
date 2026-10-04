package com.almanara.edms.document.engine.renderer;

import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shared helper for editing {@link XWPFParagraph} text without destroying
 * mixed run-level formatting (bold/italic/color/font changes within one
 * paragraph).
 *
 * The naive approach — concatenate every run's text, do a String replace on
 * the concatenation, dump the result into the first run, delete the rest —
 * silently flattens the whole paragraph to whatever formatting the first run
 * happened to have. Word routinely splits a single visible sentence across
 * several runs (e.g. because of spell-check markers or prior edits), so a
 * placeholder token can itself be split across runs even when nothing in it
 * is visually formatted differently.
 *
 * This instead computes exactly which run(s) each match spans in the
 * concatenated text, and only merges/rewrites those — every other run in the
 * paragraph is left completely untouched.
 *
 * Used by both {@link WordFileTemplateRenderer} (regex {{table.field}} token
 * replacement at render time) and TemplateMappingService (literal
 * static-text replacement at template-authoring time, for the UI Mapper
 * flow).
 */

public final class WordRunTextUtil {

    private WordRunTextUtil() {
    }

    /**
     * Replaces every match of {@code pattern} in the paragraph's visible
     * text. {@code resolver} is called once per match (matcher positioned on
     * that match) and must return the replacement text.
     */
    public static void replaceAllTokens(XWPFParagraph paragraph, Pattern pattern,
            Function<Matcher, String> resolver) {
        List<XWPFRun> runs = paragraph.getRuns();
        if (runs == null || runs.isEmpty()) {
            return;
        }

        String fullText = buildFullText(runs);
        if (fullText.isEmpty()) {
            return;
        }

        Matcher matcher = pattern.matcher(fullText);
        List<int[]> spans = new ArrayList<>();
        List<String> replacements = new ArrayList<>();
        while (matcher.find()) {
            spans.add(new int[] { matcher.start(), matcher.end() });
            replacements.add(resolver.apply(matcher));
        }
        if (spans.isEmpty()) {
            return;
        }

        applySpans(paragraph, runs, spans, replacements);
    }

    /**
     * Replaces every literal (non-regex) occurrence of {@code literal} in
     * the paragraph's visible text with {@code replacement}.
     */
    public static void replaceLiteral(XWPFParagraph paragraph, String literal, String replacement) {
        if (literal == null || literal.isEmpty()) {
            return;
        }
        List<XWPFRun> runs = paragraph.getRuns();
        if (runs == null || runs.isEmpty()) {
            return;
        }

        String fullText = buildFullText(runs);
        List<int[]> spans = new ArrayList<>();
        List<String> replacements = new ArrayList<>();
        int from = 0;
        int idx;
        while ((idx = fullText.indexOf(literal, from)) != -1) {
            spans.add(new int[] { idx, idx + literal.length() });
            replacements.add(replacement);
            from = idx + literal.length();
        }
        if (spans.isEmpty()) {
            return;
        }

        applySpans(paragraph, runs, spans, replacements);
    }

    private static String buildFullText(List<XWPFRun> runs) {
        StringBuilder sb = new StringBuilder();
        for (XWPFRun run : runs) {
            String t = run.getText(0);
            sb.append(t == null ? "" : t);
        }
        return sb.toString();
    }

    /**
     * Applies pre-computed [start,end) spans (in the concatenated-run-text
     * coordinate space, non-overlapping, ascending order) by merging only
     * the runs each span actually touches. Processed last-to-first so run
     * removals for one span never invalidate the start offsets already
     * computed for an earlier (lower-index) span — those live strictly
     * before the current span's start and are never removed.
     */
    private static void applySpans(XWPFParagraph paragraph, List<XWPFRun> runs,
            List<int[]> spans, List<String> replacements) {
        int[] runStart = new int[runs.size()];
        int[] runEnd = new int[runs.size()];
        int pos = 0;
        for (int i = 0; i < runs.size(); i++) {
            String t = runs.get(i).getText(0);
            int len = (t == null) ? 0 : t.length();
            runStart[i] = pos;
            pos += len;
            runEnd[i] = pos;
        }

        for (int m = spans.size() - 1; m >= 0; m--) {
            int start = spans.get(m)[0];
            int end = spans.get(m)[1];
            String replacement = replacements.get(m);

            int firstRunIdx = -1;
            int lastRunIdx = -1;
            for (int i = 0; i < runs.size(); i++) {
                if (runEnd[i] > start && runStart[i] < end) {
                    if (firstRunIdx == -1) {
                        firstRunIdx = i;
                    }
                    lastRunIdx = i;
                }
            }
            if (firstRunIdx == -1) {
                continue; // shouldn't happen — span came from this same run text
            }

            XWPFRun firstRun = runs.get(firstRunIdx);
            String firstText = firstRun.getText(0);
            if (firstText == null) {
                firstText = "";
            }
            int localStart = start - runStart[firstRunIdx];

            if (firstRunIdx == lastRunIdx) {
                int localEnd = end - runStart[firstRunIdx];
                String before = firstText.substring(0, localStart);
                String after = firstText.substring(Math.min(localEnd, firstText.length()));
                writeText(firstRun, before + replacement + after);
            } else {
                XWPFRun lastRun = runs.get(lastRunIdx);
                String lastText = lastRun.getText(0);
                if (lastText == null) {
                    lastText = "";
                }
                int localEnd = end - runStart[lastRunIdx];
                String before = firstText.substring(0, localStart);
                String after = lastText.substring(Math.min(localEnd, lastText.length()));
                writeText(firstRun, before + replacement + after);

                // Only the intermediate/spanned runs disappear — every run
                // outside [firstRunIdx, lastRunIdx] keeps its own formatting.
                // removeRun() also updates the paragraph's run list, and
                // getRuns() is an unmodifiable view of it, so it must not be
                // mutated here.
                for (int i = lastRunIdx; i > firstRunIdx; i--) {
                    paragraph.removeRun(i);
                }
            }
        }
    }

    /**
     * Writes {@code text} into the run: characters that are not valid in XML are dropped (POI would otherwise write
     * them as '?'), and every line break becomes a real Word break, because a newline inside {@code w:t} renders as a
     * space.
     */
    static void writeText(XWPFRun run, String text) {
        String[] lines = sanitize(text).replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        run.setText(lines[0], 0);
        for (int i = 1; i < lines.length; i++) {
            run.addBreak();
            run.setText(lines[i], run.getCTR().sizeOfTArray());
        }
    }

    /** Removes everything XML 1.0 does not allow (control characters, U+FFFE/U+FFFF, unpaired surrogates). */
    static String sanitize(String text) {
        StringBuilder clean = new StringBuilder(text.length());
        text.codePoints().filter(cp -> cp == 0x9 || cp == 0xA || cp == 0xD || (cp >= 0x20 && cp <= 0xD7FF)
                || (cp >= 0xE000 && cp <= 0xFFFD) || (cp >= 0x10000 && cp <= 0x10FFFF))
                .forEach(clean::appendCodePoint);
        return clean.toString();
    }
}
