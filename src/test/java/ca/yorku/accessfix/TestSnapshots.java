package ca.yorku.accessfix;

import ca.yorku.accessfix.domain.PageSnapshot;
import ca.yorku.accessfix.eval.StaticPageSnapshotBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

/** Test helpers for building PageSnapshots without launching Playwright Chromium. */
public final class TestSnapshots {

    private TestSnapshots() {
    }

    public static PageSnapshot ofHtml(String html) {
        return StaticPageSnapshotBuilder.fromHtml(html, null);
    }

    public static PageSnapshot ofHtml(String html, Set<String> hiddenIds, Map<String, byte[]> screenshots) {
        Document doc = Jsoup.parse(html);
        doc.outputSettings().prettyPrint(false);
        int index = 0;
        for (Element el : doc.select("*")) {
            if ("#root".equals(el.normalName())) {
                continue;
            }
            el.attr(PageSnapshot.ID_ATTR, "e" + index++);
        }
        return new PageSnapshot(doc.outerHtml(), hiddenIds, screenshots);
    }

    public static String readSample(String name) {
        try {
            return Files.readString(Path.of("samples", name));
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read sample " + name, e);
        }
    }
}
