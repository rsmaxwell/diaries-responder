package com.rsmaxwell.diaries.responder.migration.migration0028;

import static org.junit.jupiter.api.Assertions.*;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HtmlSourceReviewTest {
    private ReviewedInputs.Item item(String src,String caption,String link,String allocation) throws Exception {
        Map<String,String> source=new HashMap<>();source.put("disposition","CONVERT_TO_IMAGE");
        Map<String,String> image=new HashMap<>();image.put("original_src",src);
        image.put("original_src_sha256",ReviewedInputs.sha(src));image.put("image_text",caption);
        Map<String,String> v=new HashMap<>();v.put("image_link_url_PRIVATE",link);v.put("text_allocation",allocation);
        return new ReviewedInputs.Item(84L,Map.copyOf(source),Map.copyOf(image),Map.copyOf(v));
    }
    @Test void preservesPlainFigcaption() throws Exception {
        var input=item("images/whitley.png","Whitley Park","","");
        var r=HtmlSourceReview.validate(input,"<figure><img src=\"images/whitley.png\"><figcaption>Whitley Park</figcaption></figure>");
        assertEquals("Whitley Park",r.visibleText());
    }
    @Test void preservesReviewedImageWrapperLink() throws Exception {
        String href="https://example.org/a?x=1&amp;y=2";
        var input=item("images/whitley.png","Whitley Park","https://example.org/a?x=1&y=2","");
        var r=HtmlSourceReview.validate(input,"<figure><a href=\""+href+"\"><img src=\"images/whitley.png\"></a><figcaption>Whitley Park</figcaption></figure>");
        assertEquals("https://example.org/a?x=1&y=2",r.imageLink());
    }
    @Test void unexplainedNarrativeFailsClosed() throws Exception {
        var input=item("images/whitley.png","Whitley Park","","");
        assertThrows(IllegalArgumentException.class,()->HtmlSourceReview.validate(input,
             "<p>Unreviewed diary narrative</p><img src=\"images/whitley.png\"><p>Whitley Park</p>"));
    }
    @Test void unreviewedLinkChangeFailsClosed() throws Exception {
        var input=item("images/whitley.png","Whitley Park","https://example.org/right","");
        assertThrows(IllegalArgumentException.class,()->HtmlSourceReview.validate(input,
             "<a href=\"https://example.org/wrong\"><img src=\"images/whitley.png\"></a><p>Whitley Park</p>"));
    }
    @Test void multipleImagesFailClosed() throws Exception {
        var input=item("images/whitley.png","Whitley Park","","");
        assertThrows(IllegalArgumentException.class,()->HtmlSourceReview.validate(input,
             "<img src=\"images/whitley.png\"><img src=\"images/other.png\"><p>Whitley Park</p>"));
    }
    @Test void reviewedMinorCaptionTypoMayBeCorrected() throws Exception {
        var input=item("images/whitley.png","Commercial Hotel","","Remove only the stray quotation mark after image");
        var r=HtmlSourceReview.validate(input,"<img src=\"images/whitley.png\"><p>Commercial Hotel\"</p>");
        assertEquals("Commercial Hotel\"",r.visibleText());
    }
}
