package app.jarvis.automation

import android.text.Html
import app.jarvis.ai.AppJson
import app.jarvis.core.Secrets
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.io.readByteArray
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.net.URI
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Recherche, lecture de pages et météo. */
class WebTools(private val http: HttpClient, private val secrets: Secrets) {

    private val AGENT = "JarvisAssistant/1.0 (Android)"

    private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull
    private suspend fun HttpResponse.json(): JsonObject {
        if (!status.isSuccess()) fail("Le service a répondu par une erreur (code ${status.value}).")
        return AppJson.parseToJsonElement(bodyAsText()).jsonObject
    }
    private fun plain(html: String) = Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT).toString().trim()

    private suspend fun ToolContext.tavily(query: String, key: String): String {
        val r = http.post("https://api.tavily.com/search") {
            header("Authorization", "Bearer $key")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("query", query); put("max_results", 6); put("include_answer", true) }.toString())
        }.let { if (it.status.value == 401) fail("La clé Tavily est refusée.") else it.json() }
        val answer = r["answer"].text()?.let { "Synthèse : $it\n\n" }.orEmpty()
        return answer + (r["results"] as? JsonArray).orEmpty().joinToString("\n\n") {
            val o = it.jsonObject
            o["url"].text()?.let(::rememberUrl)
            "${o["title"].text()}\n${o["url"].text()}\n${o["content"].text()?.take(900)}"
        }
    }

    private suspend fun ToolContext.free(query: String): String = coroutineScope {
        val wiki = async {
            runCatching {
                val r = http.get("https://fr.wikipedia.org/w/api.php") {
                    header("User-Agent", AGENT)
                    parameter("action", "query"); parameter("list", "search"); parameter("srsearch", query); parameter("srlimit", 5); parameter("format", "json"); parameter("utf8", 1)
                }.json()
                ((r["query"] as? JsonObject)?.get("search") as? JsonArray).orEmpty().map {
                    val o = it.jsonObject
                    val url = "https://fr.wikipedia.org/?curid=${o["pageid"].text()}"
                    rememberUrl(url)
                    "${o["title"].text()} (Wikipédia)\n$url\n${plain(o["snippet"].text().orEmpty())}"
                }
            }.getOrDefault(emptyList())
        }
        val ddg = async {
            runCatching {
                val r = http.get("https://api.duckduckgo.com/") { parameter("q", query); parameter("format", "json"); parameter("no_html", 1); parameter("skip_disambig", 1) }.json()
                val abstract = r["AbstractText"].text()?.takeIf { it.isNotBlank() }?.let { a ->
                    r["AbstractURL"].text()?.let(::rememberUrl); "${r["Heading"].text()} (DuckDuckGo)\n${r["AbstractURL"].text()}\n$a"
                }
                listOfNotNull(abstract)
            }.getOrDefault(emptyList())
        }
        val all = ddg.await() + wiki.await()
        if (all.isEmpty()) fail("Aucun résultat. Sans clé Tavily, la recherche se limite à Wikipédia et aux réponses directes de DuckDuckGo.")
        "Recherche limitée (Wikipédia et DuckDuckGo, sans clé Tavily) :\n\n" + all.joinToString("\n\n")
    }

    private fun publicUrl(url: String): String {
        val uri = runCatching { URI(url) }.getOrNull()
        val host = uri?.host?.lowercase() ?: fail("Adresse invalide.")
        val local = host == "localhost" || host.endsWith(".local") || host.contains(':') ||
            Regex("^(10|127|0)\\.|^192\\.168\\.|^169\\.254\\.|^172\\.(1[6-9]|2\\d|3[01])\\.").containsMatchIn(host) || '.' !in host
        if (uri.scheme !in listOf("http", "https") || local) fail("Seules les adresses web publiques sont autorisées.")
        return url
    }

    private suspend fun ToolContext.page(url: String): String {
        publicUrl(url)
        // Empêche un texte malveillant de faire envoyer des données vers une adresse de son choix.
        if (!knowsUrl(url)) confirmIfTainted("Consulter la page $url")
        val response = http.get(url) { header("User-Agent", AGENT); header("Accept", "text/html,text/plain,application/json") }
        if (!response.status.isSuccess()) fail("La page a répondu par une erreur (code ${response.status.value}).")
        val raw = response.bodyAsChannel().readRemaining(1_500_000).readByteArray().decodeToString()
        val title = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE).find(raw)?.groupValues?.get(1)?.let(::plain).orEmpty()
        val main = Regex("<(article|main)[\\s>][\\s\\S]*</\\1>", RegexOption.IGNORE_CASE).find(raw)?.value ?: raw
        val text = plain(main.replace(Regex("<(script|style|noscript|svg|nav|header|footer|form)[\\s>][\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE), " "))
            .replace(Regex("\\n{3,}"), "\n\n").replace("\uFFFC", "")
        if (text.length < 40) fail("Cette page ne contient pas de texte lisible sans navigateur.")
        return "$title\n\n${text.take(9000)}" + if (text.length > 9000) "\n(texte coupé)" else ""
    }

    private val sky = mapOf(0 to "ciel dégagé", 1 to "plutôt dégagé", 2 to "partiellement nuageux", 3 to "couvert", 45 to "brouillard", 48 to "brouillard givrant",
        51 to "bruine légère", 53 to "bruine", 55 to "forte bruine", 56 to "bruine verglaçante", 57 to "bruine verglaçante", 61 to "pluie faible", 63 to "pluie", 65 to "forte pluie",
        66 to "pluie verglaçante", 67 to "pluie verglaçante", 71 to "neige faible", 73 to "neige", 75 to "forte neige", 77 to "neige en grains", 80 to "averses", 81 to "averses", 82 to "violentes averses",
        85 to "averses de neige", 86 to "averses de neige", 95 to "orage", 96 to "orage avec grêle", 99 to "orage avec grêle")

    private suspend fun weather(city: String): String {
        val place = (http.get("https://geocoding-api.open-meteo.com/v1/search") { parameter("name", city); parameter("count", 1); parameter("language", "fr") }
            .json()["results"] as? JsonArray)?.firstOrNull()?.jsonObject ?: fail("Ville introuvable : $city.")
        val r = http.get("https://api.open-meteo.com/v1/forecast") {
            parameter("latitude", place["latitude"].text()); parameter("longitude", place["longitude"].text()); parameter("timezone", "auto"); parameter("forecast_days", 5)
            parameter("current", "temperature_2m,apparent_temperature,weather_code,wind_speed_10m,relative_humidity_2m")
            parameter("daily", "weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max")
        }.json()
        val now = r["current"]!!.jsonObject
        val daily = r["daily"]!!.jsonObject
        fun col(name: String) = (daily[name] as JsonArray).map { it.text() }
        fun code(c: String?) = sky[c?.toIntOrNull()] ?: "temps variable"
        val days = col("time").indices.joinToString("\n") { i ->
            val d = LocalDate.parse(col("time")[i]).format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRENCH))
            "$d : ${code(col("weather_code")[i])}, de ${col("temperature_2m_min")[i]} à ${col("temperature_2m_max")[i]} °C, risque de pluie ${col("precipitation_probability_max")[i] ?: "inconnu"} %"
        }
        return "${place["name"].text()} (${place["country"].text()}). Maintenant : ${code(now["weather_code"].text())}, ${now["temperature_2m"].text()} °C, ressenti ${now["apparent_temperature"].text()} °C, " +
            "vent ${now["wind_speed_10m"].text()} km/h, humidité ${now["relative_humidity_2m"].text()} %.\nPrévisions :\n$days"
    }

    val tools = listOf(
        tool("web_search", Group.WEB, "Cherche des informations sur Internet et renvoie des extraits. Lire ensuite une page avec read_web_page si besoin.",
            { "Rechercher « ${it.str("query")} »" }, untrusted = true, params = { str("query", "Requête de recherche") }) { a ->
            secrets.get(Secrets.TAVILY)?.let { tavily(a.str("query"), it) } ?: free(a.str("query"))
        },
        tool("read_web_page", Group.WEB, "Lit le texte d'une page web publique.", { "Lire ${it.str("url")}" }, untrusted = true,
            params = { str("url", "Adresse complète") }) { page(it.str("url")) },
        tool("get_weather", Group.WEB, "Météo actuelle et prévisions sur 5 jours pour une ville.", { "Météo à ${it.str("city")}" },
            params = { str("city", "Nom de la ville") }) { weather(it.str("city")) },
    )
}
