package com.calpano.adoc.asciidoctor;

/** The highlighters that run in the browser. Those that run in Ruby are not ported. */
enum SyntaxHighlighter {
    HIGHLIGHTJS,
    PRETTIFY,
    HTML_PIPELINE;

    static SyntaxHighlighter of(String name) {
        return switch (name) {
            case "highlightjs", "highlight.js" -> HIGHLIGHTJS;
            case "prettify" -> PRETTIFY;
            case "html-pipeline" -> HTML_PIPELINE;
            default -> null;
        };
    }

    boolean hasDocinfo() {
        return this != HTML_PIPELINE;
    }

    String format(Block node, String lang, boolean nowrap) {
        if (this == HTML_PIPELINE) {
            return "<pre" + (lang == null ? "" : " lang=\"" + lang + "\"") + "><code>" + node.content()
                    + "</code></pre>";
        }
        String pre = (this == HIGHLIGHTJS ? "highlightjs" : "prettyprint") + " highlight" + (nowrap ? " nowrap" : "");
        String code = "";
        if (this == HIGHLIGHTJS) {
            if (!node.document.v20 && node.hasAttr("nohighlight-option")) {
                pre = pre.replaceFirst(" highlight", "");
            }
            code = " class=\"language-" + (lang == null ? "none" : lang) + " hljs\"";
        } else if (node.document.v20 ? node.hasAttr("linenums") : node.option("linenums")) {
            pre += " " + (node.attr("start") == null ? "linenums" : "linenums:" + node.attr("start"));
        }
        if (lang != null) {
            code += " data-lang=\"" + lang + "\"";
        }
        return "<pre class=\"" + pre + "\"><code" + code + ">" + node.content() + "</code></pre>";
    }

    String docinfo(boolean head, Document doc, String cdn, String slash) {
        if (this == HIGHLIGHTJS) {
            String base = doc.attr("highlightjsdir", cdn + "/highlight.js/9.18.3");
            if (head) {
                return "<link rel=\"stylesheet\" href=\"" + base + "/styles/" + doc.attr("highlightjs-theme", "github")
                        + ".min.css\"" + slash + ">";
            }
            StringBuilder languages = new StringBuilder();
            if (doc.hasAttr("highlightjs-languages")) {
                for (String lang : Str.split(doc.attr("highlightjs-languages", ""), ",")) {
                    languages.append("<script src=\"").append(base).append("/languages/").append(Str.lstrip(lang))
                            .append(".min.js\"></script>\n");
                }
            }
            return "<script src=\"" + base + "/highlight.min.js\"></script>\n" + languages + """
                    <script>
                    if (!hljs.initHighlighting.called) {
                      hljs.initHighlighting.called = true
                      ;[].slice.call(document.querySelectorAll('pre.highlight > code[data-lang]')).forEach(function (el) { hljs.highlightBlock(el) })
                    }
                    </script>""";
        }
        String base = doc.attr("prettifydir", cdn + "/prettify/r298");
        if (!head) {
            return "<script src=\"" + base + "/run_prettify.min.js\"></script>";
        }
        String theme = doc.attr("prettify-theme", "prettify");
        return "<link rel=\"stylesheet\" href=\""
                + (theme.startsWith("http://") || theme.startsWith("https://") ? theme : base + "/" + theme + ".min.css")
                + "\"" + slash + ">";
    }
}
