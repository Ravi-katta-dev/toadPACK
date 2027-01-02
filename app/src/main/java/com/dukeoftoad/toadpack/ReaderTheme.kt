package com.dukeoftoad.toadpack

internal enum class ReaderTheme(val label: String) {
    DARK("Dark"),
    SEPIA("Sepia"),
    LIGHT("Light");

    fun next(): ReaderTheme = when (this) {
        DARK -> SEPIA
        SEPIA -> LIGHT
        LIGHT -> DARK
    }
}

internal fun applyReaderThemeToHtml(rawHtml: String, theme: ReaderTheme): String {
    if (theme == ReaderTheme.LIGHT) return rawHtml
    val css = when (theme) {
        ReaderTheme.DARK -> """
            <style id="toadpack-reader-theme">
              html, body { background:#10100F !important; color:#EDE6D6 !important; line-height:1.58 !important; }
              body, p, li, dd, dt, div, span, td, th, caption, section, article { background-color:transparent !important; color:#EDE6D6 !important; border-color:#35322B !important; }
              h1, h2, h3, h4, h5, h6 { color:#FFB38F !important; border-color:#35322B !important; }
              a, a:visited { color:#FF8E5E !important; }
              table, .infobox, .navbox, .wikitable, .toc, blockquote, pre, code { background:#1C1B18 !important; color:#EDE6D6 !important; border-color:#3A3730 !important; }
              img, svg, table { max-width:100% !important; height:auto !important; }
              pre { overflow-x:auto !important; padding:8px !important; }
            </style>
        """.trimIndent()
        ReaderTheme.SEPIA -> """
            <style id="toadpack-reader-theme">
              html, body { background:#F4ECD8 !important; color:#2C261D !important; line-height:1.58 !important; }
              body, p, li, dd, dt, div, span, td, th, caption, section, article { background-color:transparent !important; color:#2C261D !important; border-color:#C9BFA6 !important; }
              h1, h2, h3, h4, h5, h6 { color:#4A2F1B !important; border-color:#C9BFA6 !important; }
              a, a:visited { color:#9A3B12 !important; }
              table, .infobox, .navbox, .wikitable, .toc, blockquote, pre, code { background:#EAE0C6 !important; color:#2C261D !important; border-color:#C9BFA6 !important; }
              img, svg, table { max-width:100% !important; height:auto !important; }
              pre { overflow-x:auto !important; padding:8px !important; }
            </style>
        """.trimIndent()
        ReaderTheme.LIGHT -> ""
    }
    val headClose = Regex("</head\\s*>", RegexOption.IGNORE_CASE).find(rawHtml)
    return if (headClose != null) {
        rawHtml.replaceRange(headClose.range, "$css${headClose.value}")
    } else {
        "$css\n$rawHtml"
    }
}
