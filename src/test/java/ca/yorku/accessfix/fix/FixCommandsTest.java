package ca.yorku.accessfix.fix;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ca.yorku.accessfix.TestSnapshots;
import ca.yorku.accessfix.domain.PageSnapshot;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.Test;

class FixCommandsTest {

    @Test
    void setAltAriaLabelAndLanguageExecuteAndUndoCleanly() {
        PageSnapshot snapshot = TestSnapshots.ofHtml("<html><head><title>T</title></head><body><img src=\"a.png\"><button></button></body></html>");
        Document doc = snapshot.parse();
        String htmlId = doc.selectFirst("html").attr(PageSnapshot.ID_ATTR);
        String imgId = doc.selectFirst("img").attr(PageSnapshot.ID_ATTR);
        String btnId = doc.selectFirst("button").attr(PageSnapshot.ID_ATTR);

        SetAltTextFix altFix = new SetAltTextFix("image-alt:" + imgId, imgId, "Red bike");
        assertThatThrownBy(() -> altFix.undo(snapshot)).isInstanceOf(IllegalStateException.class);
        altFix.execute(snapshot);
        assertThat(snapshot.parse().selectFirst("img").attr("alt")).isEqualTo("Red bike");
        altFix.undo(snapshot);
        assertThat(snapshot.parse().selectFirst("img").hasAttr("alt")).isFalse();

        SetAriaLabelFix ariaFix = new SetAriaLabelFix("button-name:" + btnId, btnId, "Help");
        ariaFix.execute(snapshot);
        assertThat(snapshot.parse().selectFirst("button").attr("aria-label")).isEqualTo("Help");
        ariaFix.undo(snapshot);
        assertThat(snapshot.parse().selectFirst("button").hasAttr("aria-label")).isFalse();

        SetLanguageFix langFix = new SetLanguageFix("page-lang:" + htmlId, htmlId, "en");
        langFix.execute(snapshot);
        assertThat(snapshot.parse().selectFirst("html").attr("lang")).isEqualTo("en");
        langFix.undo(snapshot);
        assertThat(snapshot.parse().selectFirst("html").hasAttr("lang")).isFalse();
    }

    @Test
    void addLabelHandlesIdCollisionAndWrappingLabelAndUndoes() {
        PageSnapshot snapshot = TestSnapshots.ofHtml(
                "<html lang=\"en\"><head><title>T</title></head><body><div id=\"af-e4\"></div><label><input type=\"email\"></label></body></html>");
        Document doc = snapshot.parse();
        Element input = doc.selectFirst("input");
        String inputId = input.attr(PageSnapshot.ID_ATTR);
        // Ensure af-<inputId> collides if inputId happens to be e4, or test explicit collision:
        doc.selectFirst("div").attr("id", "af-" + inputId);
        snapshot.update(doc);

        AddLabelFix fix = new AddLabelFix("form-label:" + inputId, inputId, "Email");
        fix.execute(snapshot);

        Document after = snapshot.parse();
        Element updatedInput = PageSnapshot.findElement(after, inputId);
        assertThat(updatedInput.id()).isEqualTo("af-" + inputId + "-2");
        Element addedLabel = PageSnapshot.findElement(after, inputId + "-label");
        assertThat(addedLabel).isNotNull();
        assertThat(addedLabel.attr("for")).isEqualTo(updatedInput.id());
        assertThat(addedLabel.closest("label")).isEqualTo(addedLabel); // Not nested inside wrapping label.

        fix.undo(snapshot);
        Document undone = snapshot.parse();
        assertThat(PageSnapshot.findElement(undone, inputId + "-label")).isNull();
        assertThat(PageSnapshot.findElement(undone, inputId).hasAttr("id")).isFalse();
    }

    @Test
    void setTitleCreatesAndEditsTitleAndUndoesBoth() {
        PageSnapshot noTitle = TestSnapshots.ofHtml("<html lang=\"en\"><head></head><body></body></html>");
        SetTitleFix addFix = new SetTitleFix("page-title:e1", "Bike Share");
        addFix.execute(noTitle);
        assertThat(noTitle.parse().title()).isEqualTo("Bike Share");
        addFix.undo(noTitle);
        assertThat(noTitle.parse().head().selectFirst("title")).isNull();

        PageSnapshot blankTitle = TestSnapshots.ofHtml("<html lang=\"en\"><head><title>   </title></head><body></body></html>");
        SetTitleFix editFix = new SetTitleFix("page-title:e1", "Bike Share");
        editFix.execute(blankTitle);
        assertThat(blankTitle.parse().title()).isEqualTo("Bike Share");
        editFix.undo(blankTitle);
        assertThat(blankTitle.parse().head().selectFirst("title").wholeText()).isEqualTo("   ");
    }
}
