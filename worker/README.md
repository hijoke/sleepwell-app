# 佳眠 Sleepwell — Cloudflare Worker 安全代理

用于将 Android 客户端的 Gemini AI 诊断与多模态音频请求安全转发至 Google Gemini API。`GEMINI_API_KEY` 严格保存在 Cloudflare 服务端 Secret 中，绝不下发到手机安装包。

## 安全特性

- **Secret 隔离**：真实 `GEMINI_API_KEY` 仅存在 Cloudflare Secret，通过 `x-goog-api-key` 请求头转发。
- **鉴权前限流**：支持绑定 Cloudflare `RATE_LIMITER` 在鉴权前按 IP 哈希限流，防范暴力穷举。
- **常量时间鉴权**：SHA-256 + `crypto.subtle.timingSafeEqual` 校验 `X-App-Auth-Token`。
- **路径与模型双白名单**：仅放行 `:generateContent` 与 `:streamGenerateContent`（SSE 流式对话），通过 `ALLOWED_MODELS` 防止高价模型滥用。
- **零内存缓冲流式转发**：请求与响应全程 Web Streams 透传，自带 25 MiB 字节流上限保护。

## 5 分钟部署指南

### 1. 生成你的 `APP_AUTH_TOKEN`

这是一个由你自己随机生成的共享访问密码（两端填同一串值）：

```bash
openssl rand -hex 32
# 或：node -e "console.log(require('crypto').randomBytes(32).toString('hex'))"
```

### 2. 登录并部署到 Cloudflare

```bash
cd worker
npm install
npx wrangler login

# 写入真实 Gemini API Key（从 Google AI Studio 获取）
npx wrangler secret put GEMINI_API_KEY

# 粘贴第 1 步生成的 64 位随机字符串
npx wrangler secret put APP_AUTH_TOKEN

# 部署（部署后会输出 https://sleepwell-gemini-proxy.<你的子域>.workers.dev）
npm run deploy
```

> 如需中国大陆更稳直连，可在 Cloudflare Dashboard → Workers → Settings → Domains & Routes 绑定你自己的自定义域名。

### 3. 验证连通性

```bash
curl -i https://<你的Worker域名>/health \
  -H "X-App-Auth-Token: <你生成的APP_AUTH_TOKEN>"
```

## 运行单元测试

```bash
cd worker
npm test
```
