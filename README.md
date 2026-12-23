# 佳眠 Sleepwell (v2.0)

**本地优先 · 开源隐私的佳明手表 × 离线神经网络鼾声 × 多模型 AI 私人睡眠教练**  
*A local-first, privacy-focused Android sleep & recovery coach combining Garmin Personal API biometrics, on-device Google YAMNet snore/apnea screening, and multi-provider AI reasoning.*

[![License: MIT](https://img.shields.io/badge/License-MIT-green.svg)](LICENSE)
[![Android MinSDK 26](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-brightgreen.svg)](android-app/)
[![Cloudflare Workers](https://img.shields.io/badge/Proxy-Cloudflare%20Workers-orange.svg)](worker/)

---

## ✨ 为什么做「佳眠 Sleepwell」？

佳明手表（Garmin）硬件采集极其扎实，但原厂 App 的「睡眠分数」经常让普通人困惑：
- **为什么手表打 84 分，早上醒来却头沉没劲？（假高分）**
- **昨天没跑步只上班开了半天会，为什么今天 HRV 掉了？（白天隐性消耗）**
- **昨晚后半夜老醒，到底是打鼾呼吸停顿、吃太撑、还是快感冒了？（身体异常雷达）**
- **今天到底几点之后不能喝茶/咖啡？今晚几点睡、怎么睡最能回血？**

**Sleepwell v2.0** 借鉴了 Oura、WHOOP、Rise Science、SnoreLab、Bevel 等顶尖睡眠应用的科学算法，全部运行在**你自己的手机本地数据库**中，零中心服务器、零订阅费、全大白话指导，并支持自由切换 **7 种主流 AI 引擎**。

---

## 🧠 核心能力一览

### 1. 睡眠科学与深度恢复算法（全本地离线计算）
- **恢复指数 Readiness（0–100）+ 4 档行动灯**：融合个人 21–30 天滚动中位数/IQR、`ln(RMSSD)` 7 天 vs 30 天趋势（最小有效变化 SWC）、睡眠时长冷启动保护（熬夜 4 小时绝不误判绿灯）。
- **身体异常雷达（Symptom Radar）**：联合监测夜间皮肤温度偏移、静息心率、呼吸频率与 HRV，提前 1–2 天预警潜在受凉、病毒感染或过度疲劳。
- **夜间心率形态（HR Curve Shape）**：自动判别「吊床型（理想）」「缓降型（晚消化/饮酒/晚练）」「谷底偏晚」「高位拉平」，并配合入睡前 3 小时身体电量充能斜率（含高电量封顶保护）精准识别「假高分」。
- **指数衰减睡眠债（Exponential Sleep Debt）+ 规律度 SRI（0–100）+ 生物钟时型**：支持午睡抵扣、好睡逐日还债，自动推算你的「褪黑素黄金入睡窗」「午后精力低谷」与「动态停茶/咖啡截止点」。
- **AI 反哺校准本地引擎（越用越准的闭环自进化）**：一键让任意 AI 对比你近 30 天的手表数据、晨起 1–5 分主观体感和生活标签，在严格生理安全边界内微调离线算法的个人睡眠需求、停茶提前时长、假高分充能线与晚练截止窗口，**没网时本地分析也越来越懂你的体质**，且随时可一键恢复默认。
- **14 天睡眠科就诊参考摘要**：如反复检出高呼吸风险，可一键导出 Markdown 摘要供呼吸睡眠科医生参考。

### 2. SOTA 离线鼾声与疑似呼吸停顿监测（手机本地零上传）
- **两级离线声学管线**：
  1. **512-FFT 频谱 DSP**：零内存抖动实时分析 4 子带能量比、频谱平坦度 SFM（自动拒识空调/风扇白噪声）、周期节律与 **「静默 ≥10 秒后爆发急促喘息」呼吸停顿状态机**（配合 15 秒环形预录缓冲，完整留存停顿前后证据）。
  2. **端侧 Google YAMNet 神经网络（LiteRT）**：4 MB 量化模型零拷贝运行在手机本地，对每个片段做 521 类声学事件复核，过滤翻身、敲击、车声等误报。
  3. **13 维 MFCC 本地声纹 + 手表时间轴对齐**：点一次 `[是我]` / `[伴侣]` 即可离线学习声纹分离，并与佳明手表分期对齐（完整保留睡眠→清醒瞬间 `SLEEP_AROUSAL_TRANSITION` 惊醒事件）。
- **可选云端原声复核**：使用 Gemini（代理或直连）时，可把高优先级切片发给多模态大模型二次精判声纹与呼吸风险。

### 3. 多模型 AI 睡眠教练（支持 7 种接口 · 流式打字机追问）
手机端支持实时 SSE 流式对话与每周 CBT-I 睡眠训练复盘，内置 **7 个 AI 接入选项**，每个平台的地址、密钥与模型独立存储在硬件 Keystore 中，随时切换互不覆盖：

| AI 引擎选项 | 默认接口地址 | 推荐模型 | 国内直连 | 云端听鼾声原声 |
| :--- | :--- | :--- | :---: | :---: |
| **Gemini · Cloudflare 代理（推荐）** | 你的自建 Worker HTTPS 地址 | `gemini-3.5-flash-lite` / `gemini-3.6-flash` | ✅ | ✅ 原生多模态 |
| **Google Gemini 官方直连** | `https://generativelanguage.googleapis.com` | `gemini-3.5-flash-lite` / `gemini-3.8-flash` | 需代理 | ✅ 原生多模态 |
| **DeepSeek 深度求索** | `https://api.deepseek.com/v1` | `deepseek-chat` / `deepseek-reasoner` | ✅ | 本地 YAMNet 识别 |
| **通义千问 Qwen（阿里云百炼）** | `https://dashscope.aliyuncs.com/compatible-mode/v1` | `qwen-plus` / `qwen3.7-plus` / `qwen3.8-flash` | ✅ | 本地 YAMNet 识别 |
| **MiniMax 开放平台** | `https://api.minimaxi.com/v1` | `MiniMax-M4` / `MiniMax-M4-Highspeed` | ✅ | 本地 YAMNet 识别 |
| **OpenAI (GPT)** | `https://api.openai.com/v1` | `gpt-4o-mini` / `gpt-4.1-mini` / `gpt-5-mini` | 需代理/中转 | 本地 YAMNet 识别 |
| **自定义 OpenAI 兼容接口** | 任意 `/v1` 地址（硅基流动/Kimi/GLM/Ollama 等） | 自由填写 | 视服务商 | 本地 YAMNet 识别 |

> 💡 客户端会自动过滤 DeepSeek-R1 / MiniMax / Qwen 思考模型输出的 `<think>...</think>` 过程，只把干净清晰的建议呈现在界面上。

### 4. 极简护眼 UI 与三段式教练提醒
- **自动护眼昼夜主题**：白天暖米色低饱和浅色，晚 21:00–早 07:00 自动切入 **OLED 纯黑暗夜模式**，睡前看手机不刺眼。
- **3+1 清晰导航**：今日教练（下拉刷新 + 恢复圆环 + 节律时间表） / 夜间与标签（整夜分期×心率×鼾声叠加图 + 1 秒随手记标签） / 趋势与周报（可滑动查每日的 21 天基线图 + AI 周报） + 右上角独立设置页。
- **贴心自动提醒**：晨起检测到真实睡眠后推送早报、下午动态提醒停茶/咖啡、睡前 15 或 30 分钟温柔提醒放手机与关灯。

---

## 🚀 保姆级上手教程（不懂代码也能 5 分钟配好）

### 第一步：安装 App
1. 前往本仓库右侧 [**Releases**](../../releases) 下载最新 `Sleepwell-v2.0.0.apk` 安装到 Android 8.0+ 手机；或参考下方 [从源码编译](#-开发者从源码编译)。
2. 首次打开后，点主页右上角 **⚙️ 设置**。

### 第二步：绑定佳明手表（Garmin Personal API）
1. 在电脑浏览器登录佳明开发者/个人数据平台申请 **Personal API Key**：
   - 中国大陆佳明用户（`garmin.cn`）：在 App 设置中选择 **「中国大陆（garmin.cn）」**
   - 国际版佳明用户（`garmin.com`）：选择 **「国际版（garmin.com）」**
2. 把 API Key 粘贴进「佳明手表同步」卡片，点击 **保存佳明密钥**，然后点 **全量同步 30 天**（之后回首页下拉即可极速增量同步，首次同步真实佳明会自动清理任何演示数据）。

### 第三步：选择并配置你的 AI 引擎（二选一，极简！）

#### 方案 A（最省事，零部署）：直接用 DeepSeek / 通义千问 / MiniMax / OpenAI / Gemini 直连
1. 在 App 的 **⚙️ 设置 → AI 睡眠教练引擎** 中，点选你想用的平台（例如 **DeepSeek**、**通义千问**、**MiniMax** 或 **Gemini 直连**）。
2. 接口地址和推荐模型会自动填好，只需粘贴你在对应官网申请的 **API Key**。
3. 点击 **保存并启用** → 点 **测试连通性**，提示 `HTTP 200` 即可立刻使用！

#### 方案 B（国内直连 Gemini 且支持云端听鼾声）：免费部署 Cloudflare Worker 代理
如果你希望在国内稳定直连 Google Gemini，同时手机端不存 `GEMINI_API_KEY`、并启用云端多模态听鼾声复核，可以花 2 分钟在 Cloudflare 免费套餐部署本仓库自带的 [`worker/`](worker/) 代理：

1. **生成你自己的 `APP_AUTH_TOKEN`（防盗刷暗号）**：  
   在任意电脑终端执行下面任意一条命令，生成一串 64 位随机十六进制密钥并复制保存：
   ```bash
   # macOS / Linux / Git Bash
   openssl rand -hex 32

   # 或者使用 Node.js
   node -e "console.log(require('crypto').randomBytes(32).toString('hex'))"

   # 或者使用 Python 3
   python3 -c "import secrets; print(secrets.token_hex(32))"
   ```
2. **部署 Worker 并写入两个加密 Secret**：
   ```bash
   cd worker
   npm install
   npx wrangler login
   npx wrangler deploy

   # 1) 填入你的 Google AI Studio GEMINI_API_KEY
   npx wrangler secret put GEMINI_API_KEY

   # 2) 填入刚才自己生成的 64 位随机 APP_AUTH_TOKEN
   npx wrangler secret put APP_AUTH_TOKEN
   ```
3. **填回手机 App**：  
   在 App 的 **⚙️ 设置 → AI 睡眠教练引擎 → Gemini 代理** 中：
   - **Cloudflare Worker 地址**：填刚才部署输出的 `https://sleepwell-gemini-proxy.<你的子域>.workers.dev`（或绑定的自定义 HTTPS 域名）。
   - **Worker X-App-Auth-Token**：填刚才生成的 64 位随机密钥。
   - 点击 **保存并启用** → **测试连通性**，搞定！

> 详细 Worker 安全策略、模型白名单与自定义域名说明见 [`worker/README.md`](worker/README.md)。

---

## 🛠️ 开发者从源码编译

### 环境要求
- JDK 17+（推荐 OpenJDK 21）
- Android SDK Platform 35 & Build Tools 35
- Node.js 22+（用于测试与部署 Cloudflare Worker）

### 运行测试与构建
```bash
# 1. 运行 Cloudflare Worker 单元测试（9 项安全与流式代理测试）
cd worker && npm test

# 2. 运行 Android 单元测试（睡眠科学引擎、FFT/呼吸停顿/MFCC、多模型 AI、Garmin 解析等）
cd ../android-app
gradle testDebugUnitTest

# 3. 构建 Debug APK
gradle assembleDebug

# 4. 构建混淆压缩的 Release APK（可选配置签名）
# 在 android-app/keystore.properties 中填入 storeFile/storePassword/keyAlias/keyPassword
# 或通过环境变量 SLEEPWELL_KEYSTORE_PATH / SLEEPWELL_KEYSTORE_PASSWORD / SLEEPWELL_KEY_ALIAS / SLEEPWELL_KEY_PASSWORD 注入
gradle assembleRelease
```

---

## 🔒 隐私安全与免责声明

- **本地优先**：你的睡眠、心率、HRV、标签和夜间录音全部仅存在手机私有目录；所有 API Key 均通过 **Android Keystore AES-256-GCM** 硬件加密保存，导出的 JSON/ZIP 备份绝不含任何密钥。详见 [`SECURITY.md`](SECURITY.md)。
- **开源许可**：本项目基于 [MIT License](LICENSE) 开源；内置端侧声学模型 Google YAMNet 遵循 Apache 2.0 协议，详见 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)。
- **医疗免责声明**：本应用为个人睡眠与健康习惯辅助工具，**不构成任何医疗器械或临床诊断建议**。若反复监测到疑似呼吸停顿、大口喘息或夜间血氧跌破 90%，请及时前往正规医院呼吸睡眠科进行多导睡眠监测（PSG）。
