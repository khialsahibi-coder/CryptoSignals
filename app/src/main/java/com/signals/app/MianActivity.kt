package com.signals.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

const val RR = 5.0          // reward : risk = 5 : 1
const val ATR_MULT = 1.5    // stop distance = 1.5 x ATR(14) on 1h

data class Signal(
    val symbol: String, val entry: Double, val stop: Double, val target: Double,
    val change24h: Double, val volSpike: Double, val breakout: Boolean, val score: Double
)

object Scanner {
    // Public market-data endpoint, no API key needed
    private const val BASE = "https://data-api.binance.vision"

    private fun get(path: String): String {
        val c = URL(BASE + path).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 10000
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    suspend fun scan(): List<Signal> = withContext(Dispatchers.IO) {
        val tickers = JSONArray(get("/api/v3/ticker/24hr"))
        val movers = (0 until tickers.length()).map { tickers.getJSONObject(it) }
            .filter {
                val s = it.getString("symbol")
                s.endsWith("USDT") && !Regex("(UP|DOWN|BULL|BEAR)USDT$").containsMatchIn(s) &&
                    it.getDouble("quoteVolume") > 5_000_000 &&
                    it.getDouble("priceChangePercent") > 4.0
            }
            .sortedByDescending { it.getDouble("priceChangePercent") }
            .take(20)

        coroutineScope {
            movers.map { t -> async { runCatching { analyze(t.getString("symbol"), t.getDouble("priceChangePercent")) }.getOrNull() } }
                .awaitAll().filterNotNull().sortedByDescending { it.score }
        }
    }

    private fun analyze(symbol: String, change: Double): Signal? {
        val k = JSONArray(get("/api/v3/klines?symbol=$symbol&interval=1h&limit=60"))
        val n = k.length()
        if (n < 40) return null
        fun f(i: Int, j: Int) = k.getJSONArray(i).getString(j).toDouble()
        val high = (0 until n).map { f(it, 2) }
        val low = (0 until n).map { f(it, 3) }
        val close = (0 until n).map { f(it, 4) }
        val vol = (0 until n).map { f(it, 5) }

        // ATR(14)
        val tr = (n - 14 until n).map { i ->
            maxOf(high[i] - low[i], Math.abs(high[i] - close[i - 1]), Math.abs(low[i] - close[i - 1]))
        }
        val atr = tr.average()

        // Volume spike: last 3 candles vs previous 20
        val recent = vol.subList(n - 3, n).average()
        val base = vol.subList(n - 23, n - 3).average()
        val spike = if (base > 0) recent / base else 0.0

        // Breakout: close above previous 20-candle high
        val prevHigh = high.subList(n - 21, n - 1).max()
        val breakout = close[n - 1] >= prevHigh

        if (spike < 1.5) return null

        val entry = close[n - 1]
        val risk = ATR_MULT * atr
        val stop = entry - risk
        val target = entry + RR * risk
        val score = spike * 2 + change / 5 + if (breakout) 3 else 0
        return Signal(symbol, entry, stop, target, change, spike, breakout, score)
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { App() } }
    }
}

@Composable
fun App() {
    var signals by remember { mutableStateOf<List<Signal>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun refresh() = scope.launch {
        loading = true; error = null
        try { signals = Scanner.scan() } catch (e: Exception) { error = e.message }
        loading = false
    }
    LaunchedEffect(Unit) { refresh() }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.padding(16.dp).statusBarsPadding()) {
            Text("Crypto Signals · 1:5 R/R", style = MaterialTheme.typography.headlineSmall)
            Text("Long setups on coins with volume + momentum", style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            Button(onClick = { refresh() }, enabled = !loading) { Text(if (loading) "Scanning…" else "Scan now") }
            error?.let { Text("Error: $it", color = Color.Red) }
            Spacer(Modifier.height(8.dp))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(signals) { SignalCard(it) }
                item {
                    Text(
                        "Not financial advice. A 1:5 ratio only breaks even at ~17% win rate. Signals can and will fail; risk only 1% of your account per trade.",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
    }
}

fun fmt(d: Double) = if (d >= 1) "%.4f".format(d) else "%.8f".format(d)

@Composable
fun SignalCard(s: Signal) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(s.symbol, style = MaterialTheme.typography.titleMedium)
                Text("+%.1f%% 24h".format(s.change24h), color = Color(0xFF4CAF50))
            }
            Text("BUY  ${fmt(s.entry)}")
            Text("Stop  ${fmt(s.stop)}", color = Color(0xFFEF5350))
            Text("Target  ${fmt(s.target)}  (5R)", color = Color(0xFF4CAF50))
            Text(
                "Vol x%.1f · %s · score %.1f".format(s.volSpike, if (s.breakout) "20h breakout" else "no breakout", s.score),
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}
