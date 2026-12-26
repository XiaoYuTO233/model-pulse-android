# Model Pulse — AI 模型发布追踪 Android App

> 极低成本（纯规则 \$0/月；可选 DeepSeek 增量摘要约几毛钱/月）、纯客户端直连、手动刷新触发、离线优先（Offline-First）的全球 AI 大模型发布追踪工具。

## 核心特性

- **按需手动刷新，零后台耗电**：无后台轮询、无推送服务、无 WorkManager，仅在下拉或点击刷新时并发拉取。
- **4 个免费公开数据源（免 API Key）**：
  - **OpenRouter**：实时上线时间、上下文窗口、定价、`canonical_slug` 与 Hugging Face 关联 ID。
  - **models.dev**：流式解析并按服务白名单读取，并逐条区分原始开发方和托管平台，支持 ETag `304` 复用。
  - **AI-Model-LLM-Timeline**：官方公告链接、官宣日期与开源权重日期（支持 jsDelivr 镜像）。
  - **Hugging Face**：并发限流抓取 18 个官方组织最新权重仓库，基于结构化标签、架构和受约束的仓库命名标记 draft、量化、适配器和其他衍生权重（支持 `hf-mirror.com` 镜像）。
- **覆盖国内外 24 家主流 AI 厂商**：
  - **海外（12 家）**：Anthropic、OpenAI、Google、xAI、Meta、Mistral、Amazon、Cohere、Microsoft、NVIDIA、Perplexity、AI2。
  - **国产（12 家）**：通义千问 (Qwen)、DeepSeek、Kimi (月之暗面)、GLM (智谱)、腾讯 (混元)、Step (阶跃星辰)、MiniMax、字节跳动 (豆包)、百度 (文心)、百川、零一万物 (Yi)、科大讯飞 (星火)。
- **多源证据层 + 结构化去重合并**：
  - 保留原始观测表（`source_observations`）与别名表（`model_aliases`），保证模型 ID 长期稳定，不因规则调整误报 `NEW`。
  - 通过词序无关的结构化键（系列词 / 版本号 / 参数规模）、HF 仓库 ID 与快照关联执行强证据并查集；弱证据候选放入「疑似重复」列表由用户一键合并。
  - 精准区分 `NEW`（30 天内新发现模型，首装与新源首刷不标）与 `更新`（新快照或 PREVIEW → GA 升级）。
- **可选 DeepSeek 增量中文摘要（BYOK）**：
  - 用户自备 API Key，经 Android Keystore（AES-256-GCM）加密存入本地 DataStore。
  - 仅针对无摘要的新增/近期模型增量请求（单次上限 20 条，固定 System Prompt 提升缓存命中），内置月度调用与 Token 统计；无 Key 或异常时自动降级，不影响规则数据展示。
- **全中文界面与实用功能**：
  - **动态**：多维度筛选芯片（全部 / 新增 / 推理 / 多模态 / 开源权重 / 闭源 API / 图像视频）、厂商多选、关键词搜索、详情 BottomSheet（多时间字段、快照历史、逐条来源证据、手动合并/拆分）。
  - **厂商**：全部 / 海外 / 国产矩阵，展示模型收录数、最新模型及「距上次发布 X 天」，点击进入单厂商历史时间线。
  - **对比**：星标收藏池，支持勾选 2~3 个模型呼出横向参数/定价/能力对比表。
  - **设置**：DeepSeek 配置与连接测试、国内镜像与自定义代理前缀、数据源独立开关与状态面板、清空缓存、导出本地 JSON。

## 下载安装

前往 [Releases](https://github.com/XiaoYuTO233/model-pulse-android/releases) 页面下载最新 `model-pulse-v1.0.0-release.apk` 直接安装（要求 Android 8.0 / API 26 及以上）。

## 技术栈

| 模块 | 选型 |
| --- | --- |
| 语言与 UI | Kotlin 2.4、Jetpack Compose、Material 3（跟随系统深浅色 + 等宽数字排版）、Navigation Compose |
| 架构与注入 | MVVM + Clean Architecture、`StateFlow`、Hilt |
| 本地存储 | Room（KSP，5 张表）、DataStore Preferences、Android Keystore（AES-256-GCM） |
| 网络与解析 | OkHttp（16MB 磁盘缓存 + ETag）、Gson `JsonReader` 流式解析、`kotlinx.serialization` |
| 并发与测试 | Kotlin Coroutines（`supervisorScope` + `Semaphore`）、JUnit4、MockWebServer |

## 目录结构

```text
app/src/main/java/com/yeah/modelpulse/
├── di/               # Hilt 模块（Room、OkHttp、数据源与 DeepSeekEnricher）
├── data/
│   ├── local/        # Room Entities/DAOs/Database、AppPreferences、SecureKeyStore
│   ├── remote/       # OpenRouter / models.dev / LLM-Timeline / HuggingFace / DeepSeekEnricher
│   ├── resolve/      # 纯 Kotlin 去重合并引擎（AliasMap、NameParser、IdentityResolver、FieldFusion、BadgeCalculator）
│   └── repository/   # ModelRepository（并发容错同步、本地重算、手动合并/拆分、JSON 导出）
├── domain/model/     # 24 家标准厂商元数据
└── ui/
    ├── theme/        # Material 3 深浅色与等宽排版
    ├── timeline/     # 动态流、筛选与搜索
    ├── vendors/      # 厂商矩阵与单厂商历史时间线
    ├── compare/      # 收藏与多模型横向对比
    ├── settings/     # DeepSeek BYOK、镜像/代理、数据源面板与导出
    └── components/   # 模型卡片、详情 BottomSheet 与格式化器
```

## 本地构建

- 环境要求：JDK 17+、Android SDK（Compile SDK `37.2`，Build-Tools `37.0.0`）。
- 运行单元测试与构建 Debug APK：
  ```bash
  bash gradlew :app:testDebugUnitTest :app:assembleDebug
  ```
- **签名说明**：
  - Debug 构建若存在本地 `keystore/debug.p12` 会自动复用，否则回退至系统默认调试密钥。
  - Release 构建通过本地 `secrets.properties`（已被 `.gitignore` 忽略，不入库）指定 `release.storeFile`、`release.storeType`、`release.storePassword`、`release.keyAlias`、`release.keyPassword`，然后执行：
    ```bash
    ./gradlew :app:assembleRelease
    ```

## 设计文档

完整需求与合并去重设计见 [docs/需求与技术方案_v1.3.md](docs/需求与技术方案_v1.3.md)。

本轮数据归属、历史留存与升级说明见 [v1.0.1 数据准确性修复](docs/数据准确性修复_v1.0.1.md)。
