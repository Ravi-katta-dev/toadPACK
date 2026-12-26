package com.dukeoftoad.toadpack

import org.jsoup.Jsoup

internal fun extractReadableArticleText(html: String): String {
    val document = Jsoup.parse(html)
    document.select(
        "script, style, template, noscript, svg, iframe, object, embed, nav, footer, " +
            "#mw-navigation, #mw-panel, #mw-head, .mw-footer, .mw-jump-link, .mw-editsection, " +
            ".printfooter, .catlinks, sup.reference"
    ).remove()

    val article = document.selectFirst("#mw-content-text, .mw-parser-output, article, main, [role=main]")
        ?: document.body()
    return article.text().replace(Regex("\\s+"), " ").trim()
}