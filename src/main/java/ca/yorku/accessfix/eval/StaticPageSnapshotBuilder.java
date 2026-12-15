package ca.yorku.accessfix.eval;

import ca.yorku.accessfix.domain.PageSnapshot;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

/**
 * Builds a deterministic {@link PageSnapshot} from static HTML without launching Playwright
 * Chromium, used by {@code --eval-session} inside Docker containers.
 */
public final class StaticPageSnapshotBuilder {

    private static final String DEFAULT_HTML_PATH = "/eval/broken-page.html";
    private static final String DEFAULT_IMAGE_PATH = "/eval/bike-screenshot.png";
    private static final Pattern DISPLAY_NONE = Pattern.compile("(?i)(^|;)\\s*display\\s*:\\s*none\\b");
    private static final Pattern VISIBILITY_HIDDEN = Pattern.compile("(?i)(^|;)\\s*visibility\\s*:\\s*hidden\\b");

    private StaticPageSnapshotBuilder() {
    }

    public static PageSnapshot loadDefaultBrokenPage() {
        String html = readResourceText(DEFAULT_HTML_PATH);
        byte[] screenshot = readResourceBytes(DEFAULT_IMAGE_PATH);
        return fromHtml(html, screenshot);
    }

    public static PageSnapshot fromHtml(String html, byte[] svgImageScreenshot) {
        Document doc = Jsoup.parse(html);
        doc.outputSettings().prettyPrint(false);

        int index = 0;
        for (Element el : doc.select("*")) {
            if ("#root".equals(el.normalName())) {
                continue;
            }
            el.attr(PageSnapshot.ID_ATTR, "e" + index++);
        }

        Set<String> hiddenIds = new HashSet<>();
        for (Element el : doc.select("*")) {
            if (!"#root".equals(el.normalName()) && isSelfHidden(el)) {
                markSubtreeHidden(el, hiddenIds);
            }
        }

        Map<String, byte[]> screenshots = new HashMap<>();
        if (svgImageScreenshot != null && svgImageScreenshot.length > 0) {
            for (Element img : doc.select("img[" + PageSnapshot.ID_ATTR + "]")) {
                String id = img.attr(PageSnapshot.ID_ATTR);
                if (!hiddenIds.contains(id) && !img.hasAttr("alt")
                        && img.attr("src").trim().startsWith("data:image/")) {
                    screenshots.put(id, svgImageScreenshot);
                }
            }
        }

        return new PageSnapshot(doc.outerHtml(), Set.copyOf(hiddenIds), screenshots);
    }

    private static boolean isSelfHidden(Element el) {
        if ("head".equals(el.normalName())) {
            return true;
        }
        if (el.hasAttr("hidden")) {
            return true;
        }
        String style = el.attr("style");
        return !style.isEmpty()
                && (DISPLAY_NONE.matcher(style).find() || VISIBILITY_HIDDEN.matcher(style).find());
    }

    private static void markSubtreeHidden(Element root, Set<String> hiddenIds) {
        for (Element el : root.select("*")) {
            String id = el.attr(PageSnapshot.ID_ATTR);
            if (!id.isEmpty()) {
                hiddenIds.add(id);
            }
        }
    }

    private static String readResourceText(String path) {
        return new String(readResourceBytes(path), StandardCharsets.UTF_8);
    }

    private static byte[] readResourceBytes(String path) {
        try (InputStream in = StaticPageSnapshotBuilder.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Evaluation resource not found on classpath: " + path);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read evaluation resource " + path, e);
        }
    }
}
