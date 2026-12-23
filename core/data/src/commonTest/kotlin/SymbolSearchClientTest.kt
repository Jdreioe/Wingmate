import io.github.jdreioe.wingmate.infrastructure.OpenSymbolsClient
import io.github.jdreioe.wingmate.infrastructure.SymbolSearchClient
import kotlin.test.Test
import kotlin.test.assertEquals

class SymbolSearchClientTest {
    private fun symbol(id: String, source: SymbolSearchClient.Source) =
        SymbolSearchClient.SymbolResult(id, id, "https://example.test/$id", source)

    @Test
    fun combinedSearchInterleavesSources() {
        val ordered = SymbolSearchClient.orderCombinedResults(
            listOf(
                symbol("open-1", SymbolSearchClient.Source.OpenSymbols),
                symbol("open-2", SymbolSearchClient.Source.OpenSymbols),
                symbol("mulberry-1", SymbolSearchClient.Source.Mulberry),
                symbol("arasaac-1", SymbolSearchClient.Source.Arasaac),
            ),
            prioritizeArasaac = false,
        )

        assertEquals(listOf("open-1", "arasaac-1", "mulberry-1", "open-2"), ordered.map { it.id })
    }

    @Test
    fun downloadedArasaacSymbolsAreRankedFirst() {
        val ordered = SymbolSearchClient.orderCombinedResults(
            listOf(
                symbol("open-1", SymbolSearchClient.Source.OpenSymbols),
                symbol("mulberry-1", SymbolSearchClient.Source.Mulberry),
                symbol("arasaac-1", SymbolSearchClient.Source.Arasaac),
                symbol("arasaac-2", SymbolSearchClient.Source.Arasaac),
            ),
            prioritizeArasaac = true,
        )

        assertEquals(listOf("arasaac-1", "arasaac-2", "open-1", "mulberry-1"), ordered.map { it.id })
    }

    @Test
    fun arasaacHidesSexualDrawingsUnlessAskedFor() {
        val body = """[
            {"_id": 1, "sex": false, "keywords": [{"keyword": "dog"}]},
            {"_id": 3362, "sex": true, "keywords": [{"keyword": "penis"}]},
            {"_id": 3410, "sex": false, "keywords": [{"keyword": "vagina"}]},
            {"_id": 30056, "sex": false, "violence": true, "keywords": [{"keyword": "sexual abuse"}]},
            {"_id": 34605, "sex": true, "violence": true, "keywords": [{"keyword": "rape"}]}
        ]"""

        assertEquals(
            listOf("arasaac:1", "arasaac:30056", "arasaac:34605"),
            SymbolSearchClient.parseArasaac(body, includeSensitive = false).map { it.id },
        )
        assertEquals(5, SymbolSearchClient.parseArasaac(body, includeSensitive = true).size)
    }

    @Test
    fun openSymbolsHidesSexualDrawingsWhateverTheSearchLanguage() {
        fun symbol(id: Long, name: String, key: String, file: String) = OpenSymbolsClient.SymbolResult(
            id = id, name = name, symbol_key = key, image_url = "https://example.test/libraries/arasaac/$file",
        )
        val response = OpenSymbolsClient.SearchResponse.Success(
            listOf(
                symbol(1, "samleje", "coitus-c904033c", "coitus_1.png.varianted-skin.png"),
                symbol(2, "elske", "to-make-love-fac1a683", "to make love.png"),
                symbol(3, "erection", "erection-cdff7968", "erection.png"),
                symbol(4, "par", "couple-with-heart-849111a4", "make-love_841_g.svg"),
                symbol(5, "kyllingebryst", "chicken-breast-ab8758cf", "chicken breast.png"),
                symbol(6, "to breast-feed", "to-breast-feed-f0726bb4", "to breast-feed.png"),
                symbol(7, "sexual abuse", "sexual-abuse-1cfa316c", "sexual abuse.png"),
                symbol(8, "seks", "six-5fd0ecdb", "six.png"),
                symbol(9, "in love", "in-love-035cb3bb", "in love.png"),
            ),
        )

        fun ids(includeSensitive: Boolean) =
            (SymbolSearchClient.mapOpenSymbols(response, includeSensitive) as SymbolSearchClient.SearchResponse.Success)
                .symbols.map { it.id.removePrefix("opensymbols:").toInt() }

        assertEquals(listOf(5, 6, 7, 8, 9), ids(includeSensitive = false))
        assertEquals((1..9).toList(), ids(includeSensitive = true))
    }
}
