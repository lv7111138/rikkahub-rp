<div align="center">
  <img src="docs/icon.png" alt="App Icon" width="100" />
  <h1>RikkaHub RP</h1>

  An unofficial community fork of [RikkaHub](https://github.com/rikkahub/rikkahub) focused on native Android LLM roleplay and long-form narrative workflows.

  [简体中文](README_ZH_CN.md) | English
</div>

> [!IMPORTANT]
> **Unofficial Community Fork Notice**
> This repository (`lv7111138/rikkahub-rp`) is an independent, unofficial derivative of [RikkaHub](https://github.com/rikkahub/rikkahub) licensed under **AGPL-3.0**.
> It is **not affiliated with or endorsed by** the upstream RikkaHub project. **Please do NOT report issues or request support for this fork in the official RikkaHub repository.**
> It uses a separate application ID (`io.github.lv7111138.rikkahub.rp`) and can be installed side-by-side with the official RikkaHub app.

## ✨ Key Enhancements

Built on top of upstream RikkaHub's Material 3 Expressive UI, multi-provider support, MCP/Skills, Workspace, and local memory, **RikkaHub RP** adds:

- **SillyTavern Ecosystem Compatibility**: Import/export SillyTavern V2/V3 Character Cards (PNG/JSON), presets, Lorebooks (World Info with global & per-entry triggers/depth/scan settings), and scoped Regex scripts (visual-only / prompt-only / both).
- **Macro Engine**: Dynamic macro substitution and variable persistence (`setvar`/`getvar`, cache-friendly time macros, etc.) integrated into prompts and worldbooks.
- **Rolling Context Compression & Local Hybrid Recall**: Background four-section rolling summaries that keep full chat history visible while replacing older turns in API payloads, paired with local vector + BM25 + optional rerank recall of compressed excerpts.
- **Off-stage Narrative Assistants**:
  - **Story QA**, **Beat Advisor & Beat Plan**, **Story Outline & Outline Advisor**, **Drama Scene** (Moments / Forum / Diary / Danmaku), and **Selection Fix** (partial message polishing).
  - **Inline Action Options** and optional two-pass **Auto-Rewrite** (draft → critique → rewrite) stored as message branches.
- **Roleplay Presentation**: Dialogue/narration text colorization and dynamic character sprite/scene backgrounds.
- **Zero Telemetry & Clean Build**: Firebase Analytics/Crashlytics and upstream auto-update/sponsor endpoints have been removed. No `google-services.json` is required to build.

For detailed usage instructions (in Chinese), see [docs/USER_GUIDE.md](docs/USER_GUIDE.md).

## 🛠️ Building from Source

No `google-services.json` or external secrets are needed for debug builds.

- **Requirements**: JDK 17+, Android SDK (compileSdk 37), Android Studio or Gradle CLI.
- **Clone & Build Debug APK**:
  ```bash
  git clone https://github.com/lv7111138/rikkahub-rp.git
  cd rikkahub-rp
  ./gradlew :app:assembleGithubDebug
  ```
- **Run Unit Tests**:
  ```bash
  ./gradlew :app:testGithubDebugUnitTest
  ```
- **Release Signing (Optional)**:
  Create a `local.properties` file in the project root with your own keystore credentials:
  ```properties
  storeFile=/path/to/your.keystore
  storePassword=your_store_password
  keyAlias=your_key_alias
  keyPassword=your_key_password
  ```
  Then run `./gradlew :app:assembleGithubRelease`.

## 🙏 Acknowledgements & Upstream

- Upstream project: [rikkahub/rikkahub](https://github.com/rikkahub/rikkahub) — all credit for the core architecture, UI framework, and upstream features belongs to the original RikkaHub authors and contributors.

## ⚠️ Disclaimer

This software is provided as an open-source client under the terms of the AGPL-3.0 license without warranty of any kind. Users are responsible for configuring their own API providers, complying with applicable terms of service, and managing their own data and prompts.

## 📄 License

This project is licensed under the [GNU Affero General Public License v3.0](LICENSE) (AGPL-3.0), in compliance with the upstream RikkaHub license.
