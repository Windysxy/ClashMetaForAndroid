## Android AI-Friendly Engineering

- This repository adopts the `android-ai-friendly` engineering contract and `android-autopilot` (`aap`) for fast on-device verification.
- Before adding screens, key interactive controls, or settings — or before running ADB tests — read the `android-ai-friendly` skill and [`debug-map.json`](./debug-map.json).
- Keep all debug routers (`DebugRouterActivity`) and state bridges (`DebugBridgeProvider`) strictly under `app/src/debug/` (never in `src/main/` or `src/release/`), and keep `debug-map.json` in sync when routes or bridge keys change.

## Desktop Widget Responsive Adaptation Gate

- Design Android `RemoteViews` widgets by **container capability tiers** (Slim / Horizontal / Square / Wide with explicit mathematical min safe width/height) and native `android:autoSizeTextType="uniform"` continuous text scaling — never add ad-hoc per-device magic breakpoints.
- Before releasing any widget layout or renderer change, run the debug-only 12-form-factor automated matrix verifier (`adb shell content call --uri content://com.github.metacubex.clash.alpha.debug --method verify_widget_matrix --arg theme=dark` and `theme=light`) across multiple DPIs and confirm **12/12 PASS** (0 collapsed views, 0 child overflow, 0 vertical text clip, 0 critical metric ellipsis) and inspect the generated contact-sheet PNG.
