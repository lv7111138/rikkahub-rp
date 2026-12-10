<div align="center">
  <img src="docs/icon.png" alt="App 图标" width="100" />
  <h1>RikkaHub RP</h1>

  基于 [RikkaHub](https://github.com/rikkahub/rikkahub) 的非官方社区衍生版，专注原生 Android 端的 AI 角色扮演与长篇叙事体验。

  [English](README.md) | 简体中文
</div>

> [!IMPORTANT]
> **非官方社区衍生版声明**
> 本仓库（`lv7111138/rikkahub-rp`）是基于上游 [RikkaHub](https://github.com/rikkahub/rikkahub) 按 **AGPL-3.0** 协议二次开发的非官方社区衍生版，**与官方 RikkaHub 项目无任何隶属或合作关系**。
> **请勿向官方 RikkaHub 仓库反馈本分支的任何问题或功能建议。**
> 本应用使用独立包名（`io.github.lv7111138.rikkahub.rp`），可与官方版 RikkaHub 在同一设备上共存安装。

## ✨ 核心增强特性

在继承上游 RikkaHub 的 Material 3 Expressive 界面、多模型服务商、MCP/Skills、工作区与本地记忆等能力基础上，**RikkaHub RP** 重点增强了以下功能：

- **酒馆生态兼容**：支持 SillyTavern V2/V3 角色卡（PNG / JSON）导入与导出、预设导入、世界书（全局与单条目触发/深度/扫描配置）以及三态作用域消息正则（仅显示 / 仅发送 / 双层生效）。
- **宏引擎**：支持动态宏渲染与变量持久化（`setvar`/`getvar`、缓存友好时间宏等），贯穿提示词与世界书。
- **滚动压缩与本地混合召回**：对话变长后后台生成四栏结构化滚动摘要，界面完整保留原文、请求自动替换为纪要；并支持本地向量 + BM25 + 可选精排（Rerank）混合检索早期原文碎片。
- **戏外剧情辅助工具**：
  - 支持 **剧情助手**、**剧情参谋与节拍列表**、**故事大纲与大纲参谋**、**小剧场** 以及 **选段校正**（手动 / AI 修正）。
  - 支持 **内联行动选项** 与可选的两轮 **二次生成**（初稿 → 审稿分析 → 重写终稿，以多分支保存）。
- **沉浸式展示**：支持对白与旁白染色、角色立绘动态背景切换。
- **零遥测与隐私净化**：已彻底移除 Firebase Analytics / Crashlytics 依赖，并禁用上游官方自更新与赞助商接口。

详细使用说明请查阅 [docs/USER_GUIDE.md](docs/USER_GUIDE.md)。

## 📦 下载安装

前往本仓库的 [Releases](https://github.com/lv7111138/rikkahub-rp/releases) 页面下载最新 APK 安装即可。本应用使用独立包名，可与官方版 RikkaHub 共存。

<details>
<summary>从源码自行构建（开发者可选）</summary>

环境要求：JDK 17+、Android SDK（`compileSdk 37`），无需 `google-services.json`。

```bash
git clone https://github.com/lv7111138/rikkahub-rp.git
cd rikkahub-rp
./gradlew :app:assembleGithubDebug
```

</details>

## 🙏 上游致谢

- 上游项目：[rikkahub/rikkahub](https://github.com/rikkahub/rikkahub) —— 核心客户端架构、基础 UI 框架与上游原有功能均归功于原项目作者与贡献者。

## ⚠️ 免责声明

本项目按 AGPL-3.0 协议以“按原样（AS-IS）”提供开源客户端软件，不提供任何明示或暗示担保。用户需自行配置合规的 API 服务商、遵守对应平台服务条款，并对自身的数据与提示词内容负责。

## 📄 许可证

本项目遵循上游许可，基于 [GNU Affero General Public License v3.0](LICENSE)（AGPL-3.0）开源。
