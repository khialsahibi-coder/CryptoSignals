# Crypto Signals (Android)

Scans Binance USDT pairs for coins that are "blowing up" (24h gain > 4%, volume > $5M, 1h volume spike >= 1.5x) and generates long signals with a fixed **1:5 risk/reward**:

- Entry = last 1h close
- Stop = entry − 1.5 × ATR(14, 1h)
- Target = entry + 5 × (entry − stop)

Data: public Binance market-data API (no key needed).

## Build
Push to GitHub, open **Actions → Build APK → Run workflow**, download the APK artifact.
Or open in Android Studio and press Run.

## Disclaimer
Not financial advice. Most breakout signals fail; 1:5 only works if you stay disciplined and size positions small.
