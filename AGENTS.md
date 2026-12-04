## Android AI-Friendly Engineering

- This repository adopts the `android-ai-friendly` engineering contract and `android-autopilot` (`aap`) for fast on-device verification.
- Before adding screens, key interactive controls, or settings — or before running ADB tests — read the `android-ai-friendly` skill and [`debug-map.json`](./debug-map.json).
- Keep all debug routers (`DebugRouterActivity`) and state bridges (`DebugBridgeProvider`) strictly under `app/src/debug/` (never in `src/main/` or `src/release/`), and keep `debug-map.json` in sync when routes or bridge keys change.
