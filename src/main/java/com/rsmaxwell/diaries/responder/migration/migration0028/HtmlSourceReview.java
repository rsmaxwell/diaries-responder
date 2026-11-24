package com.rsmaxwell.diaries.responder.migration.migration0028;

import java.io.StringReader;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.swing.text.MutableAttributeSet;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.parser.ParserDelegator;

/** Tolerant read-only HTML inspection; no HTML string editing or reserialization. */
public final class HtmlSourceReview {
    private HtmlSourceReview() { }

    public record Inspection(String imageSource, String imageLink, String visibleText) { }

    public static Inspection validate(ReviewedInputs.Item item, String original) throws Exception {
        var reader = new SourceReader();
        new ParserDelegator().parse(new StringReader(original), reader, true);
        ReviewedInputs.require(reader.sources.size() == 1,
                "Expected one and only one embedded image in Fragment " + item.fragmentId());
        String src = reader.sources.get(0);
        ReviewedInputs.require(src.equals(item.image().get("original_src")),
                "Live HTML img src differs from review " + item.fragmentId());
        ReviewedInputs.require(ReviewedInputs.sha(src).equals(item.image().get("original_src_sha256")),
                "Live image src hash differs " + item.fragmentId());
        String approvedUrl = item.link();
        if (!approvedUrl.isEmpty()) {
            URI uri = URI.create(approvedUrl);
            ReviewedInputs.require(uri.getHost() != null && uri.getUserInfo() == null
                    && List.of("http", "https").contains(uri.getScheme().toLowerCase(Locale.ROOT)),
                    "Invalid reviewed external link " + item.fragmentId());
        }
        ReviewedInputs.require(reader.imageLinks.size() == 1 && approvedUrl.equals(reader.imageLinks.get(0)),
                "Image-wrapping link differs from review " + item.fragmentId());
        ReviewedInputs.require(!reader.unsupportedContent,
                "Unsupported active or embedded source HTML " + item.fragmentId());
        String text = normalized(reader.visible.toString());
        String caption = normalized(item.newText());
        if (!text.equals(caption)) {
            // Reviewed caption-only corrections are explicit; this is NOT a general
            // text edit or HTML reserialization licence.
            String allocation = item.v2().get("text_allocation");
            String lower = allocation.toLowerCase(Locale.ROOT);
            String override = item.v2().getOrDefault("caption_override", "");
            boolean explicitNewCaption = !override.isBlank() && override.equals(item.newText())
                    && allocation.contains("\"" + item.newText() + "\"");
            boolean noPriorCaption = text.isEmpty() && lower.contains("no original figcaption")
                    && explicitNewCaption;
            boolean explicitSpellingFix = explicitNewCaption
                    && (allocation.contains("\"" + text + "\"") || lower.contains("make the figcaption"))
                    && (lower.contains("approved") || lower.contains("make the figcaption"))
                    && levenshtein(text, caption) <= 8;
            boolean reviewedStrayQuote = (lower.contains("stray quotation mark") || lower.contains("stray quote"))
                    && normalized(text.replace("\"", "")).equals(caption);
            ReviewedInputs.require(noPriorCaption || explicitSpellingFix || reviewedStrayQuote,
                    "Unreviewed additional text or caption change " + item.fragmentId());
        }
        return new Inspection(src, reader.imageLinks.get(0), text);
    }

    static String normalized(String value) { return value.replaceAll("\\s+", " ").strip(); }

    private static int levenshtein(String a, String b) {
        if (Math.abs(a.length()-b.length())>8) return 9;
        int[] p=new int[b.length()+1], q=new int[b.length()+1];
        for(int j=0;j<=b.length();j++) p[j]=j;
        for(int i=1;i<=a.length();i++) {
            q[0]=i;
            for(int j=1;j<=b.length();j++) q[j]=Math.min(Math.min(q[j-1]+1,p[j]+1), p[j-1]+(a.charAt(i-1)==b.charAt(j-1)?0:1));
            int[] t=p;p=q;q=t;
        }
        return p[b.length()];
    }

    private static final class SourceReader extends HTMLEditorKit.ParserCallback {
        final List<String> sources = new ArrayList<>();
        final List<String> imageLinks = new ArrayList<>();
        final StringBuilder visible = new StringBuilder();
        String currentAnchor = "";
        boolean unsupportedContent;
        @Override public void handleStartTag(HTML.Tag tag, MutableAttributeSet attr, int pos) {
            accept(tag, attr);
        }
        @Override public void handleSimpleTag(HTML.Tag tag, MutableAttributeSet attr, int pos) {
            accept(tag, attr);
        }
        private void accept(HTML.Tag tag, MutableAttributeSet attr) {
            if (tag == HTML.Tag.A) {
                Object href=attr.getAttribute(HTML.Attribute.HREF);
                currentAnchor=href==null?"":href.toString();
            }
            if (tag == HTML.Tag.IMG) {
                Object src=attr.getAttribute(HTML.Attribute.SRC);
                sources.add(src==null?"":src.toString());
                imageLinks.add(currentAnchor);
            }
            String name=tag.toString().toLowerCase(Locale.ROOT);
            if (List.of("script","iframe","object","embed","video","audio","form","input","textarea").contains(name))
                unsupportedContent=true;
        }
        @Override public void handleEndTag(HTML.Tag tag, int pos) {
            if (tag == HTML.Tag.A) currentAnchor="";
        }
        @Override public void handleText(char[] data, int pos) {
            visible.append(data).append(' ');
        }
    }
}
