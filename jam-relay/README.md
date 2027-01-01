# AudioAura Jam Relay

Tiny, zero-database, zero-API-key WebSocket + HTTP relay so **AudioAura Jam** works over **cellular**, **Wireless Android Auto**, and **remote locations** — just like Spotify Jam.

The host phone keeps its own Spotify/YouTube search and playback session; this relay simply forwards room state and guest requests (`join`, `search`, `add`).

## Deploy to Render (Free Tier)

1. Push this repository to GitHub.
2. In [Render](https://render.com), click **New → Web Service**, connect your repo, and set:
   - **Root Directory:** `jam-relay`
   - **Runtime:** `Node`
   - **Build Command:** `npm install --omit=dev`
   - **Start Command:** `npm start`
   - **Health Check Path:** `/health`
3. Copy your Render URL (for example `https://audioaura-jam-relay.onrender.com`).
4. In AudioAura → **AudioAura Jam** → **Cellular Relay**, paste that URL once. Every Jam will now generate a public HTTPS link + QR code that works on any network.

## Local Testing

```bash
cd jam-relay
npm install
npm start
# Open http://localhost:8787/health
```

## License

GPL-3.0-only (part of AudioAura / Myspoti derivative).
