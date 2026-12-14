package dev.spacestation14.launcher.data.api

import android.util.Xml
import dev.spacestation14.launcher.Config
import dev.spacestation14.launcher.data.model.NewsItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.io.StringReader

class NewsApi(private val http: OkHttpClient) {

    suspend fun fetch(): List<NewsItem> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(Config.NEWS_FEED_URL)
            .header("Accept", "application/rss+xml, application/xml, text/xml")
            .build()

        val xml = http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            response.body?.string() ?: throw IOException("Empty news feed")
        }

        parseFeed(xml)
    }

    private fun parseFeed(xml: String): List<NewsItem> {
        val items = mutableListOf<NewsItem>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(xml))

        var event = parser.eventType
        var inItem = false
        var title: String? = null
        var link: String? = null
        var published: String? = null
        var summary: String? = null

        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name.lowercase()) {
                    "item", "entry" -> {
                        inItem = true
                        title = null
                        link = null
                        published = null
                        summary = null
                    }

                    "title" -> if (inItem) {
                        title = runCatching { parser.nextText().trim() }.getOrNull()
                    }

                    "link" -> if (inItem) {
                        val href = parser.getAttributeValue(null, "href")
                        link = (href ?: runCatching { parser.nextText().trim() }.getOrNull())
                    }

                    "pubdate", "published", "updated" -> if (inItem) {
                        published = runCatching { parser.nextText().trim() }.getOrNull()
                    }

                    "description", "summary", "content" -> if (inItem && summary == null) {
                        summary = runCatching { parser.nextText().trim() }.getOrNull()
                    }
                }

                XmlPullParser.END_TAG -> {
                    val name = parser.name
                    if (inItem && (name.equals("item", true) || name.equals("entry", true))) {
                        val t = title
                        val l = link
                        if (!t.isNullOrBlank() && !l.isNullOrBlank()) {
                            items.add(NewsItem(t, l, published, summary))
                        }
                        inItem = false
                    }
                }
            }
            event = parser.next()
        }

        return items
    }
}