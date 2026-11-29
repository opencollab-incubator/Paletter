package dev.opencollab.paletter.tools.verify;

import dev.opencollab.paletter.tools.capture.CaptureStage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CodecReportTest {
    @Test
    void theFirstLineNamesTheVersionTheProtocolAndTheCodec() {
        Report report = new Report("t");
        report.versionLine = CaptureStage.versionLine("1.26.70.26", 2259, 2225);
        String markdown = report.render();
        assertTrue(markdown.startsWith("# t\n\nVersion 1.26.70.26 · protocol 2259 · Cloudburst codec used: 2225 (newer codec missing)\n"), markdown);
    }

    @Test
    void aNativeCodecIsNoGap() {
        assertEquals("Version 1.26.63.1 · protocol 2225 · Cloudburst codec used: 2225", CaptureStage.versionLine("1.26.63.1", 2225, 2225));
    }
}
